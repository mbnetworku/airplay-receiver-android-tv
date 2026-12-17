/**
 *  Copyright (C) 2011-2012  Juho Vähä-Herttua
 *
 *  This library is free software; you can redistribute it and/or
 *  modify it under the terms of the GNU Lesser General Public
 *  License as published by the Free Software Foundation; either
 *  version 2.1 of the License, or (at your option) any later version.
 *
 *  This library is distributed in the hope that it will be useful,
 *  but WITHOUT ANY WARRANTY; without even the implied warranty of
 *  MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 *  Lesser General Public License for more details.
 */

#include <stdlib.h>
#include <stdio.h>
#include <string.h>
#include <assert.h>

#include "raop.h"
#include "raop_rtp.h"
#include "raop_rtp.h"
#include "pairing.h"
#include "httpd.h"

#include "global.h"
#include "fairplay.h"
#include "netutils.h"
#include "logger.h"
#include "compat.h"
#include "raop_rtp_mirror.h"
#include "raop_ntp.h"

#include <time.h>
#include <strings.h>
#include <pthread.h>
#include <sys/socket.h>
#include "utils.h"
#include <openssl/md5.h>
#include <openssl/rand.h>

struct raop_s {
    /* Callbacks for audio and video */
    raop_callbacks_t callbacks;

    /* Logger instance */
    logger_t *logger;

    /* Pairing, HTTP daemon and RSA key */
    pairing_t *pairing;
    httpd_t *httpd;

    dnssd_t *dnssd;

    unsigned short port;

    /* Optional password (HTTP Digest) */
    char *password;
};

struct raop_conn_s {
    raop_t *raop;
    raop_ntp_t *raop_ntp;
    raop_rtp_t *raop_rtp;
    raop_rtp_mirror_t *raop_rtp_mirror;
    fairplay_t *fairplay;
    pairing_session_t *pairing;

    unsigned char *local;
    int locallen;

    unsigned char *remote;
    int remotelen;

    int authenticated;   /* the device has proven the password */
    char nonce[33];      /* Digest challenge for this connection */
    int denied;          /* the user refused this device on the TV */
    int media_stream_started;
    int video_approved;  /* the owner already said yes to video on this connection */
};
typedef struct raop_conn_s raop_conn_t;

/* ---- Password check: HTTP Digest, the same scheme web servers use and AirPlay clients prompt for ---- */
static unsigned char g_auth_ip[16];
static int g_auth_iplen = 0;
static time_t g_auth_time = 0;

static void md5_hex(const char *in, char out[33]) {
    unsigned char d[16];
    int i;
    MD5((const unsigned char *) in, strlen(in), d);
    for (i = 0; i < 16; i++) sprintf(out + 2 * i, "%02x", d[i]);
}

/* Reads key="value" (or key=value) out of an Authorization header. */
static int digest_field(const char *hdr, const char *key, char *out, size_t outlen) {
    size_t kl = strlen(key);
    const char *p = hdr;
    while ((p = strstr(p, key)) != NULL) {
        if ((p == hdr || p[-1] == ' ' || p[-1] == ',') && p[kl] == '=') {
            const char *v = p + kl + 1;
            size_t n = 0;
            if (*v == '"') { v++; while (*v && *v != '"' && n < outlen - 1) out[n++] = *v++; }
            else { while (*v && *v != ',' && *v != ' ' && n < outlen - 1) out[n++] = *v++; }
            out[n] = 0;
            return 1;
        }
        p += kl;
    }
    return 0;
}

static int check_digest(raop_conn_t *conn, const char *method, const char *auth) {
    char user[128], realm[64], nonce[64], uri[256], response[64], qop[16] = "", nc[32] = "", cnonce[128] = "";
    char buf[1024], ha1[33], ha2[33], expect[33];
    if (strncasecmp(auth, "Digest", 6) != 0) return 0;
    if (!digest_field(auth, "username", user, sizeof(user)) || !digest_field(auth, "realm", realm, sizeof(realm)) ||
        !digest_field(auth, "nonce", nonce, sizeof(nonce)) || !digest_field(auth, "uri", uri, sizeof(uri)) ||
        !digest_field(auth, "response", response, sizeof(response))) return 0;
    digest_field(auth, "qop", qop, sizeof(qop));
    digest_field(auth, "nc", nc, sizeof(nc));
    digest_field(auth, "cnonce", cnonce, sizeof(cnonce));
    if (strcmp(nonce, conn->nonce) != 0) return 0;
    snprintf(buf, sizeof(buf), "%s:%s:%s", user, realm, conn->raop->password);
    md5_hex(buf, ha1);
    snprintf(buf, sizeof(buf), "%s:%s", method, uri);
    md5_hex(buf, ha2);
    if (qop[0]) snprintf(buf, sizeof(buf), "%s:%s:%s:%s:%s:%s", ha1, nonce, nc, cnonce, qop, ha2);
    else snprintf(buf, sizeof(buf), "%s:%s:%s", ha1, nonce, ha2);
    md5_hex(buf, expect);
    return strcasecmp(expect, response) == 0;
}

#include "raop_handlers.h"

/* ---- Password gate. Returns 1 if the request was answered with "401 Unauthorized" (the caller must stop). ---- */
static int
auth_gate(raop_conn_t *conn, http_request_t *request, const char *method, const char *url, const char *cseq, http_response_t **response) {
    if (!conn->raop->password || conn->authenticated) return 0;
    int needs;
    if (cseq) {
        /* RTSP (screen mirroring): everything that pairs or starts a session needs it. /info and OPTIONS stay open. */
        needs = (!strcmp(method, "POST") && (!strcmp(url, "/pair-setup") || !strcmp(url, "/pair-verify") || !strcmp(url, "/fp-setup")))
                || !strcmp(method, "SETUP");
    } else {
        /* Plain HTTP (video): starting the event channel or a video needs it. */
        needs = !strcmp(method, "POST") && (!strcmp(url, "/reverse") || !strncmp(url, "/play", 5));
    }
    if (!needs) return 0;

    const char *auth = http_request_get_header(request, "Authorization");
    /* The same device that just proved the password may open more connections without asking again. */
    if (g_auth_iplen > 0 && conn->remotelen == g_auth_iplen && !memcmp(conn->remote, g_auth_ip, g_auth_iplen)
        && difftime(time(NULL), g_auth_time) < 600) {
        conn->authenticated = 1;
        return 0;
    }
    if (auth && conn->nonce[0] && check_digest(conn, method, auth)) {
        conn->authenticated = 1;
        if (conn->remotelen <= (int) sizeof(g_auth_ip)) {
            memcpy(g_auth_ip, conn->remote, conn->remotelen);
            g_auth_iplen = conn->remotelen;
            g_auth_time = time(NULL);
        }
        return 0;
    }
    char hdr[128];
    if (!conn->nonce[0]) {
        unsigned char r[16];
        int i;
        RAND_bytes(r, sizeof(r));
        for (i = 0; i < 16; i++) sprintf(conn->nonce + 2 * i, "%02x", r[i]);
    }
    logger_log(conn->raop->logger, LOGGER_INFO, "Password required for %s %s", method, url);
    if (*response) http_response_destroy(*response);
    *response = http_response_init(cseq ? "RTSP/1.0" : "HTTP/1.1", 401, "Unauthorized");
    if (cseq) http_response_add_header(*response, "CSeq", cseq);
    http_response_add_header(*response, "Server", "AirTunes/220.68");
    snprintf(hdr, sizeof(hdr), "Digest realm=\"raop\", nonce=\"%s\"", conn->nonce);
    http_response_add_header(*response, "WWW-Authenticate", hdr);
    if (!cseq) http_response_add_header(*response, "Content-Length", "0");
    http_response_finish(*response, NULL, 0);
    return 1;
}

/* ---- AirPlay video over plain HTTP: /server-info, /reverse, /play, /playback-info, /rate, /scrub, /stop ---- */

/* The event channel: the phone's /reverse connection, over which the TV reports what its player is doing. */
static pthread_mutex_t g_event_lock = PTHREAD_MUTEX_INITIALIZER;
static int g_event_fd = -1;
static raop_conn_t *g_event_conn = NULL;
static char g_event_session[64] = "";
#include "airplay_playlist.h"

static void
event_channel_forget(raop_conn_t *conn) {
    pthread_mutex_lock(&g_event_lock);
    if (g_event_conn == conn) { cancel_playlist(); g_event_conn = NULL; g_event_fd = -1; }
    pthread_mutex_unlock(&g_event_lock);
}

void
raop_video_event(raop_t *raop, const char *state) {
    char head[512];
    char *xml = NULL;
    uint32_t xmllen = 0;
    plist_t d = plist_new_dict();
    plist_dict_set_item(d, "category", plist_new_string("video"));
    plist_dict_set_item(d, "sessionID", plist_new_uint(1));
    plist_dict_set_item(d, "state", plist_new_string(state));
    plist_to_xml(d, &xml, &xmllen);
    plist_free(d);
    if (!xml) return;
    snprintf(head, sizeof(head),
             "POST /event HTTP/1.1\r\nContent-Type: text/x-apple-plist+xml\r\nContent-Length: %u\r\nX-Apple-Session-ID: %s\r\n\r\n",
             (unsigned) xmllen, g_event_session);
    pthread_mutex_lock(&g_event_lock);
    if (g_event_fd >= 0) {
        logger_log(raop->logger, LOGGER_INFO, "Video event: %s", state);
        send(g_event_fd, head, strlen(head), MSG_NOSIGNAL);
        send(g_event_fd, xml, xmllen, MSG_NOSIGNAL);
    } else {
        logger_log(raop->logger, LOGGER_INFO, "Video event %s dropped: no event channel", state);
    }
    pthread_mutex_unlock(&g_event_lock);
    free(xml);
}

/* Reads one value out of the query part of a URL, e.g. "value" from "/rate?value=1.0". */
static int
url_param(const char *url, const char *name, char *out, size_t outlen) {
    const char *q = strchr(url, '?');
    size_t nl = strlen(name);
    while (q) {
        q++;
        if (!strncmp(q, name, nl) && q[nl] == '=') {
            size_t n = 0;
            const char *v = q + nl + 1;
            while (*v && *v != '&' && n < outlen - 1) out[n++] = *v++;
            out[n] = 0;
            return 1;
        }
        q = strchr(q, '&');
    }
    return 0;
}

static void
http_reply_plist(http_response_t *response, plist_t root, char **body, int *bodylen) {
    uint32_t len = 0;
    plist_to_xml(root, body, &len);
    *bodylen = (int) len;
    http_response_add_header(response, "Content-Type", "text/x-apple-plist+xml");
}

static void
raop_http_request(raop_conn_t *conn, http_request_t *request, const char *method, const char *url, http_response_t **response) {
    raop_callbacks_t *cb = &conn->raop->callbacks;
    char *body = NULL;
    int bodylen = 0;
    char val[128];

    *response = http_response_init("HTTP/1.1", 200, "OK");
    http_response_add_header(*response, "Server", "AirTunes/220.68");
    if (auth_gate(conn, request, method, url, NULL, response)) return;

    logger_log(conn->raop->logger, LOGGER_INFO, "HTTP %s %s", method, url);

    if (!strcmp(method, "GET") && !strcmp(url, "/youtube")) {
        static const char page[] =
            "<!doctype html><meta charset=utf-8><meta name=viewport content=\"width=device-width,initial-scale=1\"><title>Play YouTube on TV</title><style>body{font:18px system-ui;margin:2rem auto;padding:1rem;max-width:28rem}input,button{box-sizing:border-box;width:100%;font:inherit;padding:.7rem;margin:.4rem 0}</style><h1>Play YouTube on TV</h1><form><label>YouTube video link<input id=link type=url required placeholder=\"https://youtu.be/...\" autocomplete=off></label><button>Play on TV</button></form><p role=status></p><script>\n"
            "const form=document.querySelector('form'),button=form.querySelector('button'),msg=document.querySelector('[role=status]');\n"
            "form.onsubmit=async e=>{\n"
            " e.preventDefault();\n"
            " const u=new URL(document.querySelector('#link').value),parts=u.pathname.split('/');\n"
            " let id;\n"
            " if(u.hostname==='youtu.be') id=parts[1];\n"
            " else if(['youtube.com','www.youtube.com','m.youtube.com'].includes(u.hostname)) id=u.pathname==='/watch'?u.searchParams.get('v'):['shorts','live'].includes(parts[1])?parts[2]:'';\n"
            " if(!/^[a-zA-Z0-9_-]{11}$/.test(id||'')){msg.textContent='Paste a link to a single YouTube video.';return}\n"
            " button.disabled=true;msg.textContent='Check the TV for an approval prompt.';\n"
            " try{const r=await fetch('/play',{method:'POST',headers:{'Content-Type':'text/parameters'},body:'Content-Location: https://www.youtube.com/watch?v='+id});\n"
            " msg.textContent=r.ok?'Sent to YouTube on your TV.':r.status===403?'Request declined.':'Could not start playback ('+r.status+').';}\n"
            " catch{msg.textContent='Check the TV connection and try again.'}finally{button.disabled=false}\n"
            "};</script>\n";
        body = strdup(page);
        bodylen = body ? strlen(body) : 0;
        http_response_add_header(*response, "Content-Type", "text/html; charset=utf-8");
        http_response_add_header(*response, "X-Frame-Options", "DENY");
    } else if (!strcmp(method, "GET") && !strncmp(url, "/server-info", 12)) {
        int hwlen = 0;
        const char *hw = dnssd_get_hw_addr(conn->raop->dnssd, &hwlen);
        char id[3 * MAX_HWADDR_LEN];
        utils_hwaddr_airplay(id, sizeof(id), hw, hwlen);
        plist_t d = plist_new_dict();
        plist_dict_set_item(d, "deviceid", plist_new_string(id));
        plist_dict_set_item(d, "macAddress", plist_new_string(id));
        plist_dict_set_item(d, "features", plist_new_uint((uint64_t) 0x1E << 32 | 0x5A7FFFF7));
        plist_dict_set_item(d, "model", plist_new_string(GLOBAL_MODEL));
        plist_dict_set_item(d, "vv", plist_new_uint(2));
        plist_dict_set_item(d, "protovers", plist_new_string("1.0"));
        plist_dict_set_item(d, "srcvers", plist_new_string("220.68"));
        http_reply_plist(*response, d, &body, &bodylen);
        plist_free(d);
    } else if (!strcmp(method, "POST") && !strncmp(url, "/reverse", 8)) {
        /* The phone asks to turn this connection around: from now on the TV sends events over it. */
        const char *sid = http_request_get_header(request, "X-Apple-Session-ID");
        pthread_mutex_lock(&g_event_lock);
        cancel_playlist();
        g_event_fd = httpd_current_socket;
        g_event_conn = conn;
        snprintf(g_event_session, sizeof(g_event_session), "%s", sid ? sid : "");
        pthread_mutex_unlock(&g_event_lock);
        httpd_reverse_requested = 1;
        http_response_destroy(*response);
        *response = http_response_init("HTTP/1.1", 101, "Switching Protocols");
        http_response_add_header(*response, "Upgrade", "PTTH/1.0");
        http_response_add_header(*response, "Connection", "Upgrade");
        http_response_finish(*response, NULL, 0);
        return;
    } else if (!strcmp(method, "POST") && !strcmp(url, "/action")) {
        if (!receive_playlist(conn, request)) {
            http_response_destroy(*response);
            *response = http_response_init("HTTP/1.1", 400, "Bad Request");
        }
    } else if (!strcmp(method, "POST") && !strcmp(url, "/play")) {
        int datalen = 0;
        const char *data = http_request_get_data(request, &datalen);
        char *loc = NULL;
        double start = 0.0;
        int start_in_seconds = 0;
        plist_t root = NULL;
        if (data && datalen > 8 && !memcmp(data, "bplist", 6)) {
            plist_from_bin(data, datalen, &root);
        } else if (data && datalen > 5 && !memcmp(data, "<?xml", 5)) {
            plist_from_xml(data, datalen, &root);
        }
        if (root) {
            plist_t n = plist_dict_get_item(root, "Content-Location");
            if (PLIST_IS_STRING(n)) plist_get_string_val(n, &loc);
            n = plist_dict_get_item(root, "Start-Position");
            if (PLIST_IS_REAL(n)) plist_get_real_val(n, &start);
            n = plist_dict_get_item(root, "Start-Position-Seconds");
            if (PLIST_IS_REAL(n)) {
                plist_get_real_val(n, &start);
                start_in_seconds = 1;
            } else if (PLIST_IS_UINT(n)) {
                uint64_t seconds = 0;
                plist_get_uint_val(n, &seconds);
                start = (double) seconds;
                start_in_seconds = 1;
            }
            plist_free(root);
        } else if (data && datalen > 0) {
            /* "text/parameters" form: Content-Location: <url> and Start-Position: <fraction> lines */
            char *copy = malloc(datalen + 1);
            memcpy(copy, data, datalen); copy[datalen] = 0;
            char *save = NULL;
            for (char *line = strtok_r(copy, "\r\n", &save); line; line = strtok_r(NULL, "\r\n", &save)) {
                char *value = strchr(line, ':');
                if (!value) continue;
                *value++ = 0;
                value += strspn(value, " \t");
                if (!strcasecmp(line, "Content-Location") && !loc && *value) loc = strdup(value);
                if (!strcasecmp(line, "Start-Position")) start = atof(value);
            }
            free(copy);
        }
        if (!loc) {
            logger_log(conn->raop->logger, LOGGER_WARNING, "/play without a Content-Location");
            http_response_destroy(*response);
            *response = http_response_init("HTTP/1.1", 400, "Bad Request");
        } else {
            logger_log(conn->raop->logger, LOGGER_INFO, "Video to play: %s (start %.3f)", loc, start);
            int ok = 1;
            if (cb->approve && !conn->video_approved) {
                const char *id = http_request_get_header(request, "X-Apple-Device-ID");
                ok = cb->approve(cb->cls, "", "video", id ? id : "");
                if (ok) conn->video_approved = 1;
            }
            if (!ok) {
                http_response_destroy(*response);
                *response = http_response_init("HTTP/1.1", 403, "Forbidden");
            } else {
                const char *sid = http_request_get_header(request, "X-Apple-Session-ID");
                pthread_mutex_lock(&g_event_lock);
                cancel_playlist();
                if (same_event_peer(conn, sid)) snprintf(playlist_sid, sizeof(playlist_sid), "%s", sid);
                pthread_mutex_unlock(&g_event_lock);
            }
            if (ok && cb->video_play && !cb->video_play(cb->cls, loc, start, start_in_seconds)) {
                http_response_destroy(*response);
                *response = http_response_init("HTTP/1.1", 500, "Internal Server Error");
            }
        }
        free(loc);
    } else if (!strcmp(method, "GET") && !strncmp(url, "/playback-info", 14)) {
        double dur = 0, pos = 0, rate = 0;
        int ready = 0;
        if (cb->video_info) cb->video_info(cb->cls, &dur, &pos, &rate, &ready);
        plist_t d = plist_new_dict();
        plist_dict_set_item(d, "duration", plist_new_real(dur));
        plist_dict_set_item(d, "position", plist_new_real(pos));
        plist_dict_set_item(d, "rate", plist_new_real(rate));
        plist_dict_set_item(d, "readyToPlay", plist_new_bool(ready ? 1 : 0));
        plist_dict_set_item(d, "playbackBufferEmpty", plist_new_bool(ready ? 0 : 1));
        plist_dict_set_item(d, "playbackBufferFull", plist_new_bool(ready ? 1 : 0));
        plist_dict_set_item(d, "playbackLikelyToKeepUp", plist_new_bool(ready ? 1 : 0));
        plist_t loaded = plist_new_array();
        plist_t r1 = plist_new_dict();
        plist_dict_set_item(r1, "start", plist_new_real(0.0));
        plist_dict_set_item(r1, "duration", plist_new_real(dur));
        plist_array_append_item(loaded, r1);
        plist_dict_set_item(d, "loadedTimeRanges", loaded);
        plist_t seekable = plist_new_array();
        plist_t r2 = plist_new_dict();
        plist_dict_set_item(r2, "start", plist_new_real(0.0));
        plist_dict_set_item(r2, "duration", plist_new_real(dur));
        plist_array_append_item(seekable, r2);
        plist_dict_set_item(d, "seekableTimeRanges", seekable);
        http_reply_plist(*response, d, &body, &bodylen);
        plist_free(d);
    } else if (!strcmp(method, "POST") && !strncmp(url, "/rate", 5)) {
        if (url_param(url, "value", val, sizeof(val)) && cb->video_rate) cb->video_rate(cb->cls, atof(val));
    } else if (!strncmp(url, "/scrub", 6)) {
        if (!strcmp(method, "POST")) {
            if (url_param(url, "position", val, sizeof(val)) && cb->video_seek) cb->video_seek(cb->cls, atof(val));
        } else {
            double dur = 0, pos = 0, rate = 0;
            int ready = 0;
            if (cb->video_info) cb->video_info(cb->cls, &dur, &pos, &rate, &ready);
            body = malloc(96);
            bodylen = snprintf(body, 96, "duration: %f\nposition: %f\n", dur, pos);
            http_response_add_header(*response, "Content-Type", "text/parameters");
        }
    } else if (!strcmp(method, "POST") && !strncmp(url, "/stop", 5)) {
        pthread_mutex_lock(&g_event_lock);
        cancel_playlist();
        pthread_mutex_unlock(&g_event_lock);
        if (cb->video_stop) cb->video_stop(cb->cls);
    } else {
        /* /action, /setProperty, /volume ... : nothing to do, but answer so the phone does not wait */
    }

    if (!body) http_response_add_header(*response, "Content-Length", "0");
    http_response_finish(*response, body, bodylen);
    if (body) free(body);
}

static void *
conn_init(void *opaque, unsigned char *local, int locallen, unsigned char *remote, int remotelen) {
    raop_t *raop = opaque;
    raop_conn_t *conn;

    assert(raop);

    conn = calloc(1, sizeof(raop_conn_t));
    if (!conn) {
        return NULL;
    }
    conn->raop = raop;
    conn->raop_rtp = NULL;
    conn->raop_ntp = NULL;
    conn->fairplay = fairplay_init(raop->logger);

    if (!conn->fairplay) {
        free(conn);
        return NULL;
    }
    conn->pairing = pairing_session_init(raop->pairing);
    if (!conn->pairing) {
        fairplay_destroy(conn->fairplay);
        free(conn);
        return NULL;
    }

    if (locallen == 4) {
        logger_log(conn->raop->logger, LOGGER_INFO,
                   "Local: %d.%d.%d.%d",
                   local[0], local[1], local[2], local[3]);
    } else if (locallen == 16) {
        logger_log(conn->raop->logger, LOGGER_INFO,
                   "Local: %02x%02x:%02x%02x:%02x%02x:%02x%02x:%02x%02x:%02x%02x:%02x%02x:%02x%02x",
                   local[0], local[1], local[2], local[3], local[4], local[5], local[6], local[7],
                   local[8], local[9], local[10], local[11], local[12], local[13], local[14], local[15]);
    }
    if (remotelen == 4) {
        logger_log(conn->raop->logger, LOGGER_INFO,
                   "Remote: %d.%d.%d.%d",
                   remote[0], remote[1], remote[2], remote[3]);
    } else if (remotelen == 16) {
        logger_log(conn->raop->logger, LOGGER_INFO,
                   "Remote: %02x%02x:%02x%02x:%02x%02x:%02x%02x:%02x%02x:%02x%02x:%02x%02x:%02x%02x",
                   remote[0], remote[1], remote[2], remote[3], remote[4], remote[5], remote[6], remote[7],
                   remote[8], remote[9], remote[10], remote[11], remote[12], remote[13], remote[14], remote[15]);
    }

    conn->local = malloc(locallen);
    assert(conn->local);
    memcpy(conn->local, local, locallen);

    conn->remote = malloc(remotelen);
    assert(conn->remote);
    memcpy(conn->remote, remote, remotelen);

    conn->locallen = locallen;
    conn->remotelen = remotelen;



    return conn;
}

static void
conn_request(void *ptr, http_request_t *request, http_response_t **response) {
    raop_conn_t *conn = ptr;
    logger_log(conn->raop->logger, LOGGER_DEBUG, "conn_request");
    const char *method;
    const char *url;
    const char *cseq;

    char *response_data = NULL;
    int response_datalen = 0;

    method = http_request_get_method(request);
    url = http_request_get_url(request);
    cseq = http_request_get_header(request, "CSeq");
    if (!method || !url) {
        return;
    }
    if (!cseq) {
        /* No CSeq: plain HTTP, used by AirPlay video (Safari, Photos...) */
        raop_http_request(conn, request, method, url, response);
        return;
    }

    *response = http_response_init("RTSP/1.0", 200, "OK");

    http_response_add_header(*response, "CSeq", cseq);
    //http_response_add_header(*response, "Apple-Jack-Status", "connected; type=analog");
    http_response_add_header(*response, "Server", "AirTunes/220.68");

    logger_log(conn->raop->logger, LOGGER_DEBUG, "Handling request %s with URL %s", method, url);

    /* Password */
    if (auth_gate(conn, request, method, url, cseq, response)) return;

    raop_handler_t handler = NULL;
    if (!strcmp(method, "GET") && !strcmp(url, "/info")) {
        handler = &raop_handler_info;
    } else if (!strcmp(method, "POST") && !strcmp(url, "/pair-setup")) {
        handler = &raop_handler_pairsetup;
    } else if (!strcmp(method, "POST") && !strcmp(url, "/pair-verify")) {
        handler = &raop_handler_pairverify;
    } else if (!strcmp(method, "POST") && !strcmp(url, "/fp-setup")) {
        handler = &raop_handler_fpsetup;
    } else if (!strcmp(method, "OPTIONS")) {
        handler = &raop_handler_options;
    } else if (!strcmp(method, "SETUP")) {
        handler = &raop_handler_setup;
    } else if (!strcmp(method, "GET_PARAMETER")) {
        handler = &raop_handler_get_parameter;
    } else if (!strcmp(method, "SET_PARAMETER")) {
        handler = &raop_handler_set_parameter;
    } else if (!strcmp(method, "POST") && !strcmp(url, "/feedback")) {
        handler = &raop_handler_feedback;
    } else if (!strcmp(method, "RECORD")) {
        handler = &raop_handler_record;
    } else if (!strcmp(method, "FLUSH")) {
        const char *rtpinfo;
        int next_seq = -1;

        rtpinfo = http_request_get_header(request, "RTP-Info");
        if (rtpinfo) {
            logger_log(conn->raop->logger, LOGGER_DEBUG, "Flush with RTP-Info: %s", rtpinfo);
            if (!strncmp(rtpinfo, "seq=", 4)) {
                next_seq = strtol(rtpinfo + 4, NULL, 10);
            }
        }
        if (conn->raop_rtp) {
            raop_rtp_flush(conn->raop_rtp, next_seq);
        } else {
            logger_log(conn->raop->logger, LOGGER_WARNING, "RAOP not initialized at FLUSH");
        }
    } else if (!strcmp(method, "TEARDOWN")) {
        //http_response_add_header(*response, "Connection", "close");
        if (conn->raop_rtp != NULL && raop_rtp_is_running(conn->raop_rtp)) {
            /* Destroy our RTP session */
            raop_rtp_stop(conn->raop_rtp);
        } else if (conn->raop_rtp_mirror) {
            /* Destroy our sessions */
            raop_rtp_destroy(conn->raop_rtp);
            conn->raop_rtp = NULL;
            raop_rtp_mirror_destroy(conn->raop_rtp_mirror);
            conn->raop_rtp_mirror = NULL;
        }
    }
    if (handler != NULL) {
        handler(conn, request, *response, &response_data, &response_datalen);
    }
    if (conn->denied) {
        /* The user pressed Deny on the TV: refuse and hang up. */
        http_response_destroy(*response);
        *response = http_response_init("RTSP/1.0", 403, "Forbidden");
        http_response_add_header(*response, "CSeq", cseq);
        http_response_add_header(*response, "Server", "AirTunes/220.68");
        http_response_set_disconnect(*response, 1);
        http_response_finish(*response, NULL, 0);
        if (response_data) free(response_data);
        return;
    }
    http_response_finish(*response, response_data, response_datalen);
    if (response_data) {
        free(response_data);
        response_data = NULL;
        response_datalen = 0;
    }
}

static void
conn_destroy(void *ptr) {
    raop_conn_t *conn = ptr;

    logger_log(conn->raop->logger, LOGGER_INFO, "Destroying connection");
    event_channel_forget(conn);

    if (conn->media_stream_started && conn->raop->callbacks.conn_destroy) {
        conn->raop->callbacks.conn_destroy(conn->raop->callbacks.cls);
    }

    if (conn->raop_ntp) {
        raop_ntp_destroy(conn->raop_ntp);
    }
    if (conn->raop_rtp) {
        /* This is done in case TEARDOWN was not called */
        raop_rtp_destroy(conn->raop_rtp);
    }
    if (conn->raop_rtp_mirror) {
        /* This is done in case TEARDOWN was not called */
        raop_rtp_mirror_destroy(conn->raop_rtp_mirror);
    }

    if (conn->media_stream_started) conn->raop->callbacks.video_flush(conn->raop->callbacks.cls);

    free(conn->local);
    free(conn->remote);
    pairing_session_destroy(conn->pairing);
    fairplay_destroy(conn->fairplay);
    free(conn);
}

raop_t *
raop_init(int max_clients, raop_callbacks_t *callbacks) {
    raop_t *raop;
    pairing_t *pairing;
    httpd_t *httpd;
    httpd_callbacks_t httpd_cbs;

    assert(callbacks);
    assert(max_clients > 0);
    assert(max_clients < 100);

    /* Initialize the network */
    if (netutils_init() < 0) {
        return NULL;
    }

    /* Validate the callbacks structure */
    if (!callbacks->audio_process ||
        !callbacks->video_process) {
        return NULL;
    }

    /* Allocate the raop_t structure */
    raop = calloc(1, sizeof(raop_t));
    if (!raop) {
        return NULL;
    }

    /* Initialize the logger */
    raop->logger = logger_init();
    pairing = pairing_init_generate();
    if (!pairing) {
        free(raop);
        return NULL;
    }

    /* Set HTTP callbacks to our handlers */
    memset(&httpd_cbs, 0, sizeof(httpd_cbs));
    httpd_cbs.opaque = raop;
    httpd_cbs.conn_init = &conn_init;
    httpd_cbs.conn_request = &conn_request;
    httpd_cbs.conn_destroy = &conn_destroy;

    /* Initialize the http daemon */
    httpd = httpd_init(raop->logger, &httpd_cbs, max_clients);
    if (!httpd) {
        pairing_destroy(pairing);
        free(raop);
        return NULL;
    }
    /* Copy callbacks structure */
    memcpy(&raop->callbacks, callbacks, sizeof(raop_callbacks_t));
    raop->pairing = pairing;
    raop->httpd = httpd;
    return raop;
}

void
raop_set_password(raop_t *raop, const char *password) {
    assert(raop);
    free(raop->password);
    raop->password = (password && password[0]) ? strdup(password) : NULL;
}

void
raop_destroy(raop_t *raop) {
    if (raop) {
        raop_stop(raop);
        free(raop->password);
        pairing_destroy(raop->pairing);
        httpd_destroy(raop->httpd);
        logger_destroy(raop->logger);
        free(raop);

        /* Cleanup the network */
        netutils_cleanup();
    }
}

int
raop_is_running(raop_t *raop) {
    assert(raop);

    return httpd_is_running(raop->httpd);
}

void
raop_set_log_level(raop_t *raop, int level) {
    assert(raop);

    logger_set_level(raop->logger, level);
}

void
raop_set_port(raop_t *raop, unsigned short port) {
    assert(raop);
    raop->port = port;
}

unsigned short
raop_get_port(raop_t *raop) {
    assert(raop);
    return raop->port;
}

void *
raop_get_callback_cls(raop_t *raop) {
    assert(raop);
    return raop->callbacks.cls;
}

void
raop_set_log_callback(raop_t *raop, raop_log_callback_t callback, void *cls) {
    assert(raop);

    logger_set_callback(raop->logger, callback, cls);
}

void
raop_set_dnssd(raop_t *raop, dnssd_t *dnssd) {
    assert(dnssd);
    raop->dnssd = dnssd;
}


int
raop_start(raop_t *raop, unsigned short *port) {
    assert(raop);
    assert(port);
    return httpd_start(raop->httpd, port);
}

void
raop_stop(raop_t *raop) {
    assert(raop);
    httpd_stop(raop->httpd);
}