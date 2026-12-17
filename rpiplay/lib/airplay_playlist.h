/* The HTTP server delivers replies while Media3 waits on a loader thread. */
static pthread_cond_t playlist_changed = PTHREAD_COND_INITIALIZER;
static pthread_mutex_t playlist_loader = PTHREAD_MUTEX_INITIALIZER;
static char playlist_sid[64], *pending_url, *playlist_bytes;
static int playlist_length, playlist_done;
static uint64_t sequence;

static void cancel_playlist(void) {
    /* Caller holds g_event_lock. */
    playlist_sid[0] = 0;
    playlist_done = 1;
    pthread_cond_broadcast(&playlist_changed);
}

static int same_event_peer(raop_conn_t *conn, const char *sid) {
    return sid && *sid && g_event_conn && !strcmp(sid, g_event_session)
        && g_event_conn->remotelen == conn->remotelen
        && !memcmp(g_event_conn->remote, conn->remote, conn->remotelen);
}

static int write_event_bytes(int fd, const char *p, size_t left) {
    while (left) {
        ssize_t n = send(fd, p, left, MSG_NOSIGNAL);
        if (n <= 0) return 0;
        p += n;
        left -= n;
    }
    return 1;
}

static int request_playlist(const char *url) {
    plist_t envelope = plist_new_dict(), request = plist_new_dict(), headers = plist_new_dict();
    plist_dict_set_item(headers, "X-Playback-Session-Id", plist_new_string(playlist_sid));
    plist_dict_set_item(headers, "User-Agent", plist_new_string("AppleCoreMedia/1.0"));
    plist_dict_set_item(request, "FCUP_Response_Headers", headers);
    plist_dict_set_item(request, "FCUP_Response_URL", plist_new_string(url));
    plist_dict_set_item(request, "FCUP_Response_RequestID", plist_new_uint(++sequence));
    plist_dict_set_item(request, "FCUP_Response_ClientInfo", plist_new_uint(1));
    plist_dict_set_item(request, "FCUP_Response_ClientRef", plist_new_uint(40030004));
    plist_dict_set_item(request, "sessionID", plist_new_uint(1));
    plist_dict_set_item(envelope, "type", plist_new_string("unhandledURLRequest"));
    plist_dict_set_item(envelope, "sessionID", plist_new_uint(1));
    plist_dict_set_item(envelope, "request", request);
    uint32_t len = 0;
    char *xml = NULL, header[256];
    plist_to_xml(envelope, &xml, &len);
    plist_free(envelope);
    if (!xml) return 0;
    int n = snprintf(header, sizeof(header), "POST /event HTTP/1.1\r\nX-Apple-Session-ID: %s\r\nContent-Type: text/x-apple-plist+xml\r\nContent-Length: %u\r\n\r\n", playlist_sid, len);
    int ok = write_event_bytes(g_event_fd, header, n) && write_event_bytes(g_event_fd, xml, len);
    free(xml);
    return ok;
}

char *raop_fetch_playlist(const char *url, int *length) {
    char *result = NULL;
    *length = 0;
    pthread_mutex_lock(&playlist_loader);
    pthread_mutex_lock(&g_event_lock);
    if (playlist_sid[0] && g_event_fd >= 0) {
        pending_url = strdup(url);
        playlist_done = 0;
        if (pending_url && request_playlist(url)) {
            struct timespec limit;
            clock_gettime(CLOCK_REALTIME, &limit);
            limit.tv_sec += 8;
            while (!playlist_done && pthread_cond_timedwait(&playlist_changed, &g_event_lock, &limit) == 0) {}
            result = playlist_bytes;
            *length = playlist_length;
        }
        free(pending_url);
        pending_url = playlist_bytes = NULL;
        playlist_length = 0;
    }
    pthread_mutex_unlock(&g_event_lock);
    pthread_mutex_unlock(&playlist_loader);
    return result;
}

static int receive_playlist(raop_conn_t *conn, http_request_t *req) {
    int len = 0, accepted = 0;
    const char *data = http_request_get_data(req, &len);
    if (!data || len < 8 || len > 4 * 1024 * 1024) return 0;
    plist_t root = NULL;
    plist_from_bin(data, len, &root);
    if (!root) return 0;
    char *type = NULL, *url = NULL;
    plist_get_string_val(plist_dict_get_item(root, "type"), &type);
    plist_t params = plist_dict_get_item(root, "params");
    uint64_t id = 0, status = 0, size = 0;
    if (type && !strcmp(type, "unhandledURLResponse") && PLIST_IS_DICT(params)) {
        plist_get_string_val(plist_dict_get_item(params, "FCUP_Response_URL"), &url);
        plist_get_uint_val(plist_dict_get_item(params, "FCUP_Response_RequestID"), &id);
        plist_get_uint_val(plist_dict_get_item(params, "FCUP_Response_StatusCode"), &status);
        const char *sid = http_request_get_header(req, "X-Apple-Session-ID");
        pthread_mutex_lock(&g_event_lock);
        if (!playlist_done && pending_url && url && !strcmp(pending_url, url) && id == sequence
                && same_event_peer(conn, sid) && !strcmp(playlist_sid, sid)) {
            plist_t blob = plist_dict_get_item(params, "FCUP_Response_Data");
            if (status == 200 && PLIST_IS_DATA(blob)) {
                const char *bytes = plist_get_data_ptr(blob, &size);
                if (bytes && size >= 7 && !memcmp(bytes, "#EXTM3U", 7)) {
                    playlist_bytes = malloc(size);
                    if (playlist_bytes) { memcpy(playlist_bytes, bytes, size); playlist_length = (int)size; }
                }
            }
            accepted = playlist_done = 1;
            pthread_cond_signal(&playlist_changed);
        }
        pthread_mutex_unlock(&g_event_lock);
    }
    free(type); free(url); plist_free(root);
    return accepted;
}
