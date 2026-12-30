// JNI bridge: one set of models, one live session. All calls come from the recorder's engine thread.
#include <jni.h>
#include <string.h>
#include <time.h>
#include "tinyasr.h"
static tinyasr_models *M; static tinyasr_session *S;
static double now(void) { struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t); return t.tv_sec + t.tv_nsec / 1e9; }
static jbyteArray bytes(JNIEnv *e, const char *s) {
  if (!s) s = "[]";
  jsize n = (jsize)strlen(s); jbyteArray a = (*e)->NewByteArray(e, n);
  if (a) (*e)->SetByteArrayRegion(e, a, 0, n, (const jbyte *)s);
  return a;
}
#define F(r, n) JNIEXPORT r JNICALL Java_local_voicemd_Engine_##n
F(jstring, load)(JNIEnv *e, jclass c, jstring a, jstring v, jstring p) {
  if (M) return NULL;
  char err[256] = "";
  const char *as = (*e)->GetStringUTFChars(e, a, 0), *vs = (*e)->GetStringUTFChars(e, v, 0), *ps = (*e)->GetStringUTFChars(e, p, 0);
  M = tinyasr_load_file(as, vs, err, sizeof err);
  if (M) tinyasr_set_para_file(M, ps, err, sizeof err);  // optional: without it there are just no paragraphs
  (*e)->ReleaseStringUTFChars(e, a, as); (*e)->ReleaseStringUTFChars(e, v, vs); (*e)->ReleaseStringUTFChars(e, p, ps);
  return M ? NULL : (*e)->NewStringUTF(e, err);
}
F(jstring, start)(JNIEnv *e, jclass c) {
  char err[256] = "";
  if (S) { tinyasr_session_free(S); S = NULL; }
  S = tinyasr_session_new(M, "en", now, 0, 0, err, sizeof err);
  return S ? NULL : (*e)->NewStringUTF(e, err);
}
F(jbyteArray, push)(JNIEnv *e, jclass c, jfloatArray x, jint n) {
  jfloat *p = (*e)->GetFloatArrayElements(e, x, 0);
  const char *r = tinyasr_session_push(S, p, (size_t)n);
  (*e)->ReleaseFloatArrayElements(e, x, p, JNI_ABORT);
  return bytes(e, r);
}
F(jbyteArray, finish)(JNIEnv *e, jclass c) {
  jbyteArray r = bytes(e, tinyasr_session_finish(S));
  tinyasr_session_free(S); S = NULL;
  return r;
}
