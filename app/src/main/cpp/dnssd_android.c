/*
 * Replacement for RPiPlay's dnssd.c. RPiPlay announces the TV on the network with Bonjour (dns_sd),
 * which Android does not have. This version only builds the service records and hands them to
 * Kotlin through two callbacks; Kotlin announces them with Android's own NsdManager.
 */
#include <stdlib.h>
#include <string.h>
#include <stdio.h>
#include <assert.h>

#include "dnssdint.h"
#include "dnssd.h"
#include "global.h"
#include "utils.h"

#define MAX_SERVNAME 256

typedef struct { unsigned char buf[1500]; int len; } txt_t;

struct dnssd_s {
    char *name;
    int name_len;
    char *hw_addr;
    int hw_addr_len;
    txt_t raop_txt;
    txt_t airplay_txt;
    int raop_on;
    int airplay_on;
};

/* Set by the JNI code: kind 0 = _raop._tcp, kind 1 = _airplay._tcp */
/* 1 = a password is required, shown to iPhones as pw=true in the service records */
int dnssd_android_password = 0;

void (*dnssd_android_register_cb)(int kind, const char *name, unsigned short port, const unsigned char *txt, int txt_len) = NULL;
void (*dnssd_android_unregister_cb)(int kind) = NULL;

/* DNS TXT format: one length byte, then "key=value" */
static void txt_add(txt_t *t, const char *key, const char *val) {
    int kl = (int) strlen(key), vl = (int) strlen(val);
    int total = kl + 1 + vl;
    if (total > 255 || t->len + 1 + total > (int) sizeof(t->buf)) return;
    t->buf[t->len++] = (unsigned char) total;
    memcpy(t->buf + t->len, key, kl); t->len += kl;
    t->buf[t->len++] = '=';
    memcpy(t->buf + t->len, val, vl); t->len += vl;
}

dnssd_t *dnssd_init(const char *name, int name_len, const char *hw_addr, int hw_addr_len, int *error) {
    dnssd_t *d = calloc(1, sizeof(dnssd_t));
    if (!d) { if (error) *error = DNSSD_ERROR_OUTOFMEM; return NULL; }
    d->name_len = name_len;
    d->name = calloc(1, name_len + 1);
    d->hw_addr_len = hw_addr_len;
    d->hw_addr = calloc(1, hw_addr_len);
    if (!d->name || !d->hw_addr) { free(d->name); free(d->hw_addr); free(d); if (error) *error = DNSSD_ERROR_OUTOFMEM; return NULL; }
    memcpy(d->name, name, name_len);
    memcpy(d->hw_addr, hw_addr, hw_addr_len);
    if (error) *error = DNSSD_ERROR_NOERROR;
    return d;
}

void dnssd_destroy(dnssd_t *d) {
    if (!d) return;
    free(d->name); free(d->hw_addr); free(d);
}

int dnssd_register_raop(dnssd_t *d, unsigned short port) {
    char servname[MAX_SERVNAME];
    assert(d);
    memset(&d->raop_txt, 0, sizeof(d->raop_txt));
    txt_add(&d->raop_txt, "ch", RAOP_CH);
    txt_add(&d->raop_txt, "cn", RAOP_CN);
    txt_add(&d->raop_txt, "da", RAOP_DA);
    txt_add(&d->raop_txt, "et", RAOP_ET);
    txt_add(&d->raop_txt, "vv", RAOP_VV);
    txt_add(&d->raop_txt, "ft", RAOP_FT);
    txt_add(&d->raop_txt, "am", GLOBAL_MODEL);
    txt_add(&d->raop_txt, "md", RAOP_MD);
    txt_add(&d->raop_txt, "rhd", RAOP_RHD);
    txt_add(&d->raop_txt, "pw", dnssd_android_password ? "true" : "false");
    txt_add(&d->raop_txt, "sr", RAOP_SR);
    txt_add(&d->raop_txt, "ss", RAOP_SS);
    txt_add(&d->raop_txt, "sv", RAOP_SV);
    txt_add(&d->raop_txt, "tp", RAOP_TP);
    txt_add(&d->raop_txt, "txtvers", RAOP_TXTVERS);
    txt_add(&d->raop_txt, "sf", RAOP_SF);
    txt_add(&d->raop_txt, "vs", RAOP_VS);
    txt_add(&d->raop_txt, "vn", RAOP_VN);
    txt_add(&d->raop_txt, "pk", RAOP_PK);

    if (utils_hwaddr_raop(servname, sizeof(servname), d->hw_addr, d->hw_addr_len) < 0) return -1;
    if (sizeof(servname) < strlen(servname) + 1 + d->name_len + 1) return -2;
    strncat(servname, "@", sizeof(servname) - strlen(servname) - 1);
    strncat(servname, d->name, sizeof(servname) - strlen(servname) - 1);

    d->raop_on = 1;
    if (dnssd_android_register_cb) dnssd_android_register_cb(0, servname, port, d->raop_txt.buf, d->raop_txt.len);
    return 1;
}

int dnssd_register_airplay(dnssd_t *d, unsigned short port) {
    char device_id[3 * MAX_HWADDR_LEN];
    assert(d);
    if (utils_hwaddr_airplay(device_id, sizeof(device_id), d->hw_addr, d->hw_addr_len) < 0) return -1;
    memset(&d->airplay_txt, 0, sizeof(d->airplay_txt));
    txt_add(&d->airplay_txt, "deviceid", device_id);
    txt_add(&d->airplay_txt, "features", AIRPLAY_FEATURES);
    txt_add(&d->airplay_txt, "flags", AIRPLAY_FLAGS);
    txt_add(&d->airplay_txt, "model", GLOBAL_MODEL);
    txt_add(&d->airplay_txt, "pk", AIRPLAY_PK);
    txt_add(&d->airplay_txt, "pi", AIRPLAY_PI);
    txt_add(&d->airplay_txt, "srcvers", AIRPLAY_SRCVERS);
    txt_add(&d->airplay_txt, "vv", AIRPLAY_VV);
    txt_add(&d->airplay_txt, "pw", dnssd_android_password ? "true" : "false");
    d->airplay_on = 1;
    if (dnssd_android_register_cb) dnssd_android_register_cb(1, d->name, port, d->airplay_txt.buf, d->airplay_txt.len);
    return 1;
}

const char *dnssd_get_airplay_txt(dnssd_t *d, int *length) { *length = d->airplay_txt.len; return (const char *) d->airplay_txt.buf; }
const char *dnssd_get_name(dnssd_t *d, int *length) { *length = d->name_len; return d->name; }
const char *dnssd_get_hw_addr(dnssd_t *d, int *length) { *length = d->hw_addr_len; return d->hw_addr; }

void dnssd_unregister_raop(dnssd_t *d) {
    if (!d || !d->raop_on) return;
    d->raop_on = 0;
    if (dnssd_android_unregister_cb) dnssd_android_unregister_cb(0);
}

void dnssd_unregister_airplay(dnssd_t *d) {
    if (!d || !d->airplay_on) return;
    d->airplay_on = 0;
    if (dnssd_android_unregister_cb) dnssd_android_unregister_cb(1);
}
