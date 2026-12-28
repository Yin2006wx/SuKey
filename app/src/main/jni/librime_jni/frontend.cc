#include "frontend.h"

#include <rime/candidate.h>
#include <rime/composition.h>
#include <rime/context.h>
#include <rime/menu.h>
#include <rime/schema.h>
#include <rime/service.h>
#include <utf8.h>

#include <algorithm>
#include <cstdio>
#include <memory>

#include "jni-utils.h"

using namespace rime;

namespace {

jobject buildCommitFromSession(JNIEnv* env, Session* session) {
  if (!session) {
    return env->NewObject(GlobalRef->CommitProto, GlobalRef->CommitProtoInit,
                          nullptr);
  }
  const string& commitText = session->commit_text();
  if (commitText.empty()) {
    return env->NewObject(GlobalRef->CommitProto, GlobalRef->CommitProtoInit,
                          nullptr);
  }
  FastJString jText(env, commitText);
  jobject jCommit = env->NewObject(GlobalRef->CommitProto,
                                   GlobalRef->CommitProtoInit, *jText);
  session->ResetCommitText();
  return jCommit;
}

jobject buildCompositionFromContext(JNIEnv* env, Context* ctx) {
  if (!ctx || !ctx->IsComposing()) {
    return env->NewObject(GlobalRef->CompositionProto,
                          GlobalRef->CompositionProtoInit, 0, 0, 0, 0, nullptr,
                          nullptr);
  }
  Preedit preedit = ctx->GetPreedit();
  if (preedit.text.empty()) {
    return env->NewObject(GlobalRef->CompositionProto,
                          GlobalRef->CompositionProtoInit, 0, 0, 0, 0, nullptr,
                          nullptr);
  }
  const char* t = preedit.text.data();
  const size_t len = preedit.text.size();
  const size_t caret = (std::min)(preedit.caret_pos, len);
  const size_t selStartByte = (std::min)(preedit.sel_start, len);
  const size_t selEndByte = (std::min)(preedit.sel_end, len);

  jint compLen = 0;
  jint cursorPos = 0;
  jint selStart = 0;
  jint selEnd = 0;
  JRef<jstring> jPreedit(
      env, utf8ToJStringWithUtf16Offsets(env, t, len, caret, selStartByte,
                                         selEndByte, compLen, cursorPos,
                                         selStart, selEnd));
  if (!*jPreedit || env->ExceptionCheck()) return nullptr;
  string commitPreview = ctx->GetCommitText();
  jstring jPreview = commitPreview.empty()
                         ? nullptr
                         : utf8ToJString(env, commitPreview.data(),
                                         commitPreview.size());
  if (!commitPreview.empty() && (!jPreview || env->ExceptionCheck())) {
    if (jPreview) env->DeleteLocalRef(jPreview);
    return nullptr;
  }
  jobject jComposition = env->NewObject(
      GlobalRef->CompositionProto, GlobalRef->CompositionProtoInit, compLen,
      cursorPos, selStart, selEnd, *jPreedit, jPreview);
  if (jPreview) env->DeleteLocalRef(jPreview);
  return jComposition;
}

jobject buildStatusFromSession(JNIEnv* env, Session* session) {
  Schema* schema = session ? session->schema() : nullptr;
  Context* ctx = session ? session->context() : nullptr;
  if (!schema || !ctx) {
    return env->NewObject(GlobalRef->StatusProto, GlobalRef->StatusProtoInit,
                          GlobalRef->EmptyString, GlobalRef->EmptyString,
                          JNI_TRUE, JNI_FALSE, JNI_TRUE, JNI_FALSE, JNI_FALSE,
                          JNI_FALSE, JNI_TRUE);
  }
  FastJString jSchemaId(env, schema->schema_id());
  FastJString jSchemaName(env, schema->schema_name());
  return env->NewObject(
      GlobalRef->StatusProto, GlobalRef->StatusProtoInit, *jSchemaId,
      *jSchemaName, Service::instance().disabled() ? JNI_TRUE : JNI_FALSE,
      ctx->IsComposing() ? JNI_TRUE : JNI_FALSE,
      ctx->get_option("ascii_mode") ? JNI_TRUE : JNI_FALSE,
      ctx->get_option("full_shape") ? JNI_TRUE : JNI_FALSE,
      ctx->get_option("simplification") ? JNI_TRUE : JNI_FALSE,
      ctx->get_option("traditional") ? JNI_TRUE : JNI_FALSE,
      ctx->get_option("ascii_punct") ? JNI_TRUE : JNI_FALSE);
}

jobject buildBulkCandidatesFromContext(JNIEnv* env, Context* ctx) {
  constexpr size_t kBulkLimit = 16;
  if (!ctx || !ctx->HasMenu() || ctx->get_option("_hide_candidate")) {
    return env->NewObject(GlobalRef->CandidatesBulk,
                          GlobalRef->CandidatesBulkInit, 0, 0,
                          GlobalRef->EmptyCandidateArray);
  }
  Segment& seg = ctx->composition().back();
  Menu* menu = seg.menu.get();
  const jint highlighted = static_cast<jint>(seg.selected_index);
  const size_t prepared = menu ? menu->Prepare(kBulkLimit) : 0;
  const size_t count = (std::min)(prepared, kBulkLimit);
  const jint size = count < kBulkLimit ? static_cast<jint>(count) : -1;
  if (count == 0) {
    return env->NewObject(GlobalRef->CandidatesBulk,
                          GlobalRef->CandidatesBulkInit, size, highlighted,
                          GlobalRef->EmptyCandidateArray);
  }
  std::vector<an<Candidate>> validCandidates;
  validCandidates.reserve(count);
  for (size_t i = 0; i < count; ++i) {
    auto cand = menu->GetCandidateAt(i);
    if (!cand) break;
    validCandidates.push_back(std::move(cand));
  }
  const size_t validCount = validCandidates.size();
  if (validCount == 0) {
    return env->NewObject(GlobalRef->CandidatesBulk,
                          GlobalRef->CandidatesBulkInit, 0, highlighted,
                          GlobalRef->EmptyCandidateArray);
  }
  const jint finalSize = validCount < kBulkLimit ? static_cast<jint>(validCount) : -1;
  JRef<jobjectArray> jList(
      env, env->NewObjectArray(static_cast<jsize>(validCount),
                               GlobalRef->CandidateProto, nullptr));
  if (!*jList || env->ExceptionCheck()) {
    return nullptr;
  }
  for (size_t i = 0; i < validCount; ++i) {
    const auto& cand = validCandidates[i];
    FastJString jText(env, cand->text());
    FastJString jComment(env, cand->comment());
    if (env->ExceptionCheck()) return nullptr;
    JRef jCand(env, env->NewObject(GlobalRef->CandidateProto,
                                   GlobalRef->CandidateProtoInit, *jText,
                                   *jComment, GlobalRef->EmptyString));
    if (!*jCand || env->ExceptionCheck()) return nullptr;
    env->SetObjectArrayElement(*jList, static_cast<jsize>(i), *jCand);
  }
  return env->NewObject(GlobalRef->CandidatesBulk,
                        GlobalRef->CandidatesBulkInit, finalSize, highlighted,
                        *jList);
}

jobject buildPagedCandidatesFromSession(JNIEnv* env, Session* session) {
  Context* ctx = session ? session->context() : nullptr;
  Schema* schema = session ? session->schema() : nullptr;
  const jboolean isHorizontal =
      (ctx && (ctx->get_option("_linear") || ctx->get_option("_horizontal")))
          ? JNI_TRUE
          : JNI_FALSE;
  if (!ctx || !ctx->HasMenu() || ctx->get_option("_hide_candidate")) {
    return env->NewObject(GlobalRef->CandidatesPaged,
                          GlobalRef->CandidatesPagedInit, JNI_FALSE, JNI_FALSE,
                          isHorizontal, 0, GlobalRef->EmptyCandidateArray);
  }
  Segment& seg = ctx->composition().back();
  int pageSize = schema ? schema->page_size() : 5;
  if (pageSize <= 0) pageSize = 5;
  const int selectedIndex = static_cast<int>(seg.selected_index);
  const int pageNo = selectedIndex / pageSize;
  std::unique_ptr<Page> page(seg.menu ? seg.menu->CreatePage(pageSize, pageNo)
                                      : nullptr);
  if (!page || page->candidates.empty()) {
    return env->NewObject(GlobalRef->CandidatesPaged,
                          GlobalRef->CandidatesPagedInit, JNI_FALSE, JNI_FALSE,
                          isHorizontal, 0, GlobalRef->EmptyCandidateArray);
  }
  static const string emptyStr;
  static const vector<string> emptyLabels;
  const string& selectKeys = schema ? schema->select_keys() : emptyStr;
  const vector<string>& selectLabels =
      schema ? schema->select_labels() : emptyLabels;
  const bool hasSelectLabels =
      schema && static_cast<size_t>(pageSize) <= selectLabels.size();

  // Split selectKeys by UTF-8 codepoints (never raw single byte slicing).
  std::vector<std::string> selectKeyGlyphs;
  for (size_t pos = 0; pos < selectKeys.size();) {
    uint8_t lead = static_cast<uint8_t>(selectKeys[pos]);
    size_t step = 1;
    if ((lead & 0xE0) == 0xC0) step = 2;
    else if ((lead & 0xF0) == 0xE0) step = 3;
    else if ((lead & 0xF8) == 0xF0) step = 4;
    if (pos + step > selectKeys.size()) step = selectKeys.size() - pos;
    selectKeyGlyphs.emplace_back(selectKeys.data() + pos, step);
    pos += step;
  }

  const size_t numCandidates = page->candidates.size();
  JRef<jobjectArray> jList(
      env, env->NewObjectArray(static_cast<jsize>(numCandidates),
                               GlobalRef->CandidateProto, nullptr));
  if (!*jList || env->ExceptionCheck()) {
    return nullptr;
  }
  char labelBuf[16];
  for (size_t i = 0; i < numCandidates; ++i) {
    const auto& cand = page->candidates[i];
    jstring labelRef = GlobalRef->EmptyString;
    bool ownsLabel = false;
    if (hasSelectLabels && static_cast<int>(i) < pageSize) {
      if (!selectLabels[i].empty()) {
        labelRef = utf8ToJString(env, selectLabels[i].data(), selectLabels[i].size());
        ownsLabel = true;
      }
    } else if (i < selectKeyGlyphs.size()) {
      labelRef = utf8ToJString(env, selectKeyGlyphs[i].data(), selectKeyGlyphs[i].size());
      ownsLabel = true;
    } else {
      int n = std::snprintf(labelBuf, sizeof(labelBuf), "%zu", (i + 1) % 10);
      labelRef = utf8ToJString(env, labelBuf, n > 0 ? static_cast<size_t>(n) : 0);
      ownsLabel = true;
    }
    if (!labelRef || env->ExceptionCheck()) {
      if (ownsLabel && labelRef) env->DeleteLocalRef(labelRef);
      return nullptr;
    }
    FastJString jText(env, cand->text());
    FastJString jComment(env, cand->comment());
    if (env->ExceptionCheck()) {
      if (ownsLabel) env->DeleteLocalRef(labelRef);
      return nullptr;
    }
    JRef jCand(env, env->NewObject(GlobalRef->CandidateProto,
                                   GlobalRef->CandidateProtoInit, *jText,
                                   *jComment, labelRef));
    if (ownsLabel) env->DeleteLocalRef(labelRef);
    if (!*jCand || env->ExceptionCheck()) return nullptr;
    env->SetObjectArrayElement(*jList, static_cast<jsize>(i), *jCand);
  }
  return env->NewObject(
      GlobalRef->CandidatesPaged, GlobalRef->CandidatesPagedInit,
      pageNo != 0 ? JNI_TRUE : JNI_FALSE,
      !page->is_last_page ? JNI_TRUE : JNI_FALSE, isHorizontal,
      selectedIndex % pageSize, *jList);
}

}  // namespace

size_t rime_get_highlighted_candidate_index(RimeSessionId session_id) {
  an<Session> session(Service::instance().GetSession(session_id));
  if (!session) return 0;
  Context* ctx = session->context();
  if (!ctx || !ctx->HasMenu()) return 0;
  auto& seg(ctx->composition().back());
  return seg.selected_index;
}

jobject rime_build_commit(JNIEnv* env, RimeSessionId session_id) {
  an<Session> session(Service::instance().GetSession(session_id));
  return buildCommitFromSession(env, session.get());
}

jobject rime_build_context(JNIEnv* env, RimeSessionId session_id,
                           jboolean include_menu) {
  an<Session> session(Service::instance().GetSession(session_id));
  Context* ctx = session ? session->context() : nullptr;
  if (!ctx) {
    JRef jEmptyComp(env, buildCompositionFromContext(env, nullptr));
    return env->NewObject(GlobalRef->ContextProto, GlobalRef->ContextProtoInit,
                          *jEmptyComp, GlobalRef->EmptyString, 0);
  }
  JRef jComp(env, buildCompositionFromContext(env, ctx));
  FastJString jInput(env, ctx->input());
  return env->NewObject(GlobalRef->ContextProto, GlobalRef->ContextProtoInit,
                        *jComp, *jInput, static_cast<jint>(ctx->caret_pos()));
}

jobject rime_build_status(JNIEnv* env, RimeSessionId session_id) {
  an<Session> session(Service::instance().GetSession(session_id));
  return buildStatusFromSession(env, session.get());
}

jobjectArray rime_get_candidates(JNIEnv* env, RimeSessionId session_id,
                                 jint start_index, jint limit) {
  constexpr size_t kMaxCandidateDepth = 1000;
  if (limit <= 0 || start_index < 0) {
    return GlobalRef->EmptyCandidateArray;
  }
  const size_t start = static_cast<size_t>(start_index);
  if (start >= kMaxCandidateDepth) {
    return GlobalRef->EmptyCandidateArray;
  }
  an<Session> session(Service::instance().GetSession(session_id));
  Context* ctx = session ? session->context() : nullptr;
  if (!ctx || !ctx->HasMenu() || ctx->get_option("_hide_candidate")) {
    return GlobalRef->EmptyCandidateArray;
  }
  Menu* menu = ctx->composition().back().menu.get();
  if (!menu) {
    return GlobalRef->EmptyCandidateArray;
  }
  const size_t maxCount =
      (std::min)(static_cast<size_t>(limit), kMaxCandidateDepth - start);
  const size_t prepared = menu->Prepare(start + maxCount);
  if (prepared <= start) {
    return GlobalRef->EmptyCandidateArray;
  }
  const size_t count = (std::min)(prepared - start, maxCount);
  std::vector<an<Candidate>> validCandidates;
  validCandidates.reserve(count);
  for (size_t i = 0; i < count; ++i) {
    auto cand = menu->GetCandidateAt(start + i);
    if (!cand) break;
    validCandidates.push_back(std::move(cand));
  }
  if (validCandidates.empty()) {
    return GlobalRef->EmptyCandidateArray;
  }
  jobjectArray array =
      env->NewObjectArray(static_cast<jsize>(validCandidates.size()),
                          GlobalRef->CandidateProto, nullptr);
  if (!array || env->ExceptionCheck()) {
    return nullptr;
  }
  for (size_t i = 0; i < validCandidates.size(); ++i) {
    const auto& cand = validCandidates[i];
    FastJString jText(env, cand->text());
    FastJString jComment(env, cand->comment());
    if (env->ExceptionCheck()) return nullptr;
    JRef jCand(env, env->NewObject(GlobalRef->CandidateProto,
                                   GlobalRef->CandidateProtoInit, *jText,
                                   *jComment, GlobalRef->EmptyString));
    if (!*jCand || env->ExceptionCheck()) return nullptr;
    env->SetObjectArrayElement(array, static_cast<jsize>(i), *jCand);
  }
  return array;
}

jobject rime_build_response(JNIEnv* env, RimeSessionId session_id,
                            jboolean paging_mode) {
  an<Session> session(Service::instance().GetSession(session_id));
  Context* ctx = session ? session->context() : nullptr;
  JRef jCommit(env, buildCommitFromSession(env, session.get()));
  if (!*jCommit || env->ExceptionCheck()) return nullptr;
  JRef jComposition(env, buildCompositionFromContext(env, ctx));
  if (!*jComposition || env->ExceptionCheck()) return nullptr;
  JRef jStatus(env, buildStatusFromSession(env, session.get()));
  if (!*jStatus || env->ExceptionCheck()) return nullptr;
  JRef jCandidates(
      env, paging_mode ? buildPagedCandidatesFromSession(env, session.get())
                       : buildBulkCandidatesFromContext(env, ctx));
  if (!*jCandidates || env->ExceptionCheck()) return nullptr;
  return env->NewObject(GlobalRef->RimeResponse, GlobalRef->RimeResponseInit,
                        *jCommit, *jComposition, *jCandidates, *jStatus);
}
