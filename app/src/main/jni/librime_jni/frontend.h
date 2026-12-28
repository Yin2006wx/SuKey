#pragma once

#include <jni.h>
#include <rime_api.h>

#ifdef __cplusplus
extern "C" {
#endif

size_t rime_get_highlighted_candidate_index(RimeSessionId session_id);

jobject rime_build_commit(JNIEnv* env, RimeSessionId session_id);
jobject rime_build_context(JNIEnv* env, RimeSessionId session_id,
                           jboolean include_menu);
jobject rime_build_status(JNIEnv* env, RimeSessionId session_id);
jobjectArray rime_get_candidates(JNIEnv* env, RimeSessionId session_id,
                                 jint start_index, jint limit);
jobject rime_build_response(JNIEnv* env, RimeSessionId session_id,
                            jboolean paging_mode);

#ifdef __cplusplus
}
#endif
