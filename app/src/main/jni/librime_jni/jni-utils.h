/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
#pragma once

#include <jni.h>

#include <cstdint>
#include <cstring>
#include <string>

// Safely decodes standard UTF-8 (including 4-byte supplementary planes like emoji
// and CJK Ext B-I) into UTF-16 for JNI NewString(), replacing invalid byte
// sequences with U+FFFD so ART CheckJNI never aborts on non-Modified UTF-8.
static inline jstring utf8ToJString(JNIEnv* env, const char* data, size_t len) {
  if (!data || len == 0) {
    static const jchar emptyChar = 0;
    return env->NewString(&emptyChar, 0);
  }
  std::u16string u16;
  u16.reserve(len);
  size_t i = 0;
  while (i < len) {
    uint8_t c = static_cast<uint8_t>(data[i]);
    uint32_t cp = 0xFFFD;
    if (c < 0x80) {
      cp = c;
      i += 1;
    } else if ((c & 0xE0) == 0xC0 && i + 1 < len) {
      uint8_t c1 = static_cast<uint8_t>(data[i + 1]);
      if ((c1 & 0xC0) == 0x80) {
        uint32_t v = ((c & 0x1F) << 6) | (c1 & 0x3F);
        if (v >= 0x80) cp = v;
        i += 2;
      } else {
        i += 1;
      }
    } else if ((c & 0xF0) == 0xE0 && i + 2 < len) {
      uint8_t c1 = static_cast<uint8_t>(data[i + 1]);
      uint8_t c2 = static_cast<uint8_t>(data[i + 2]);
      if ((c1 & 0xC0) == 0x80 && (c2 & 0xC0) == 0x80) {
        uint32_t v = ((c & 0x0F) << 12) | ((c1 & 0x3F) << 6) | (c2 & 0x3F);
        if (v >= 0x800 && !(v >= 0xD800 && v <= 0xDFFF)) cp = v;
        i += 3;
      } else {
        i += 1;
      }
    } else if ((c & 0xF8) == 0xF0 && i + 3 < len) {
      uint8_t c1 = static_cast<uint8_t>(data[i + 1]);
      uint8_t c2 = static_cast<uint8_t>(data[i + 2]);
      uint8_t c3 = static_cast<uint8_t>(data[i + 3]);
      if ((c1 & 0xC0) == 0x80 && (c2 & 0xC0) == 0x80 && (c3 & 0xC0) == 0x80) {
        uint32_t v = ((c & 0x07) << 18) | ((c1 & 0x3F) << 12) |
                     ((c2 & 0x3F) << 6) | (c3 & 0x3F);
        if (v >= 0x10000 && v <= 0x10FFFF) cp = v;
        i += 4;
      } else {
        i += 1;
      }
    } else {
      i += 1;
    }
    if (cp <= 0xFFFF) {
      u16.push_back(static_cast<char16_t>(cp));
    } else {
      cp -= 0x10000;
      u16.push_back(static_cast<char16_t>(0xD800 + (cp >> 10)));
      u16.push_back(static_cast<char16_t>(0xDC00 + (cp & 0x3FF)));
    }
  }
  return env->NewString(reinterpret_cast<const jchar*>(u16.data()),
                        static_cast<jsize>(u16.size()));
}

// Decodes UTF-8 to UTF-16 while computing exact UTF-16 code-unit offsets for
// byte indices so Kotlin/Android spans and cursor positions never split surrogates.
static inline jstring utf8ToJStringWithUtf16Offsets(
    JNIEnv* env, const char* data, size_t len, size_t caretByte,
    size_t selStartByte, size_t selEndByte, jint& outLen, jint& outCaret,
    jint& outSelStart, jint& outSelEnd) {
  outLen = 0;
  outCaret = 0;
  outSelStart = 0;
  outSelEnd = 0;
  if (!data || len == 0) {
    static const jchar emptyChar = 0;
    return env->NewString(&emptyChar, 0);
  }
  std::u16string u16;
  u16.reserve(len);
  bool caretSet = false;
  bool selStartSet = false;
  bool selEndSet = false;
  size_t i = 0;
  while (i < len) {
    if (!caretSet && i >= caretByte) {
      outCaret = static_cast<jint>(u16.size());
      caretSet = true;
    }
    if (!selStartSet && i >= selStartByte) {
      outSelStart = static_cast<jint>(u16.size());
      selStartSet = true;
    }
    if (!selEndSet && i >= selEndByte) {
      outSelEnd = static_cast<jint>(u16.size());
      selEndSet = true;
    }
    uint8_t c = static_cast<uint8_t>(data[i]);
    uint32_t cp = 0xFFFD;
    if (c < 0x80) {
      cp = c;
      i += 1;
    } else if ((c & 0xE0) == 0xC0 && i + 1 < len) {
      uint8_t c1 = static_cast<uint8_t>(data[i + 1]);
      if ((c1 & 0xC0) == 0x80) {
        uint32_t v = ((c & 0x1F) << 6) | (c1 & 0x3F);
        if (v >= 0x80) cp = v;
        i += 2;
      } else {
        i += 1;
      }
    } else if ((c & 0xF0) == 0xE0 && i + 2 < len) {
      uint8_t c1 = static_cast<uint8_t>(data[i + 1]);
      uint8_t c2 = static_cast<uint8_t>(data[i + 2]);
      if ((c1 & 0xC0) == 0x80 && (c2 & 0xC0) == 0x80) {
        uint32_t v = ((c & 0x0F) << 12) | ((c1 & 0x3F) << 6) | (c2 & 0x3F);
        if (v >= 0x800 && !(v >= 0xD800 && v <= 0xDFFF)) cp = v;
        i += 3;
      } else {
        i += 1;
      }
    } else if ((c & 0xF8) == 0xF0 && i + 3 < len) {
      uint8_t c1 = static_cast<uint8_t>(data[i + 1]);
      uint8_t c2 = static_cast<uint8_t>(data[i + 2]);
      uint8_t c3 = static_cast<uint8_t>(data[i + 3]);
      if ((c1 & 0xC0) == 0x80 && (c2 & 0xC0) == 0x80 && (c3 & 0xC0) == 0x80) {
        uint32_t v = ((c & 0x07) << 18) | ((c1 & 0x3F) << 12) |
                     ((c2 & 0x3F) << 6) | (c3 & 0x3F);
        if (v >= 0x10000 && v <= 0x10FFFF) cp = v;
        i += 4;
      } else {
        i += 1;
      }
    } else {
      i += 1;
    }
    if (cp <= 0xFFFF) {
      u16.push_back(static_cast<char16_t>(cp));
    } else {
      cp -= 0x10000;
      u16.push_back(static_cast<char16_t>(0xD800 + (cp >> 10)));
      u16.push_back(static_cast<char16_t>(0xDC00 + (cp & 0x3FF)));
    }
  }
  outLen = static_cast<jint>(u16.size());
  if (!caretSet) outCaret = outLen;
  if (!selStartSet) outSelStart = outLen;
  if (!selEndSet) outSelEnd = outLen;
  return env->NewString(reinterpret_cast<const jchar*>(u16.data()),
                        static_cast<jsize>(u16.size()));
}

static inline size_t safeUtf8Distance(const char* data, size_t byteLen) {
  if (!data || byteLen == 0) return 0;
  size_t count = 0;
  for (size_t i = 0; i < byteLen; ++i) {
    if ((static_cast<uint8_t>(data[i]) & 0xC0) != 0x80) {
      ++count;
    }
  }
  return count;
}

static inline void throwJavaException(JNIEnv* env, const char* msg) {
  jclass c = env->FindClass("java/lang/Exception");
  if (c) {
    env->ThrowNew(c, msg);
    env->DeleteLocalRef(c);
  }
}

class CString {
 private:
  JNIEnv* env_;
  jstring str_;
  const char* chr_;

 public:
  CString(JNIEnv* env, jstring str)
      : env_(env),
        str_(str),
        chr_(str ? env->GetStringUTFChars(str, nullptr) : nullptr) {}

  ~CString() {
    if (str_ && chr_) env_->ReleaseStringUTFChars(str_, chr_);
  }

  CString(const CString&) = delete;
  CString& operator=(const CString&) = delete;

  operator std::string() const { return chr_ ? std::string(chr_) : std::string(); }

  operator const char*() const { return chr_ ? chr_ : ""; }

  const char* operator*() const { return chr_ ? chr_ : ""; }
};

template <typename T = jobject>
class JRef {
 private:
  JNIEnv* env_;
  T ref_;

 public:
  JRef(JNIEnv* env, jobject ref) : env_(env), ref_(reinterpret_cast<T>(ref)) {}

  ~JRef() {
    if (ref_) env_->DeleteLocalRef(ref_);
  }

  JRef(const JRef&) = delete;
  JRef& operator=(const JRef&) = delete;

  operator T() const { return ref_; }

  T operator*() const { return ref_; }
};

class JString {
 private:
  JNIEnv* env_;
  jstring jstring_;

 public:
  JString(JNIEnv* env, const char* chars)
      : env_(env),
        jstring_(utf8ToJString(env, chars, chars ? std::strlen(chars) : 0)) {}

  JString(JNIEnv* env, const std::string& string)
      : env_(env), jstring_(utf8ToJString(env, string.data(), string.size())) {}

  ~JString() {
    if (jstring_) env_->DeleteLocalRef(jstring_);
  }

  JString(const JString&) = delete;
  JString& operator=(const JString&) = delete;

  operator jstring() const { return jstring_; }

  jstring operator*() const { return jstring_; }
};

class JEnv {
 private:
  JNIEnv* env = nullptr;
  JavaVM* jvm_;
  bool attached_ = false;

 public:
  explicit JEnv(JavaVM* jvm) : jvm_(jvm) {
    if (jvm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) ==
        JNI_EDETACHED) {
      attached_ = jvm->AttachCurrentThread(&env, nullptr) == JNI_OK;
    }
  }

  ~JEnv() {
    if (attached_) jvm_->DetachCurrentThread();
  }

  JEnv(const JEnv&) = delete;
  JEnv& operator=(const JEnv&) = delete;
  JEnv(JEnv&&) = delete;
  JEnv& operator=(JEnv&&) = delete;

  operator JNIEnv*() { return env; }

  JNIEnv* operator->() { return env; }
};

class GlobalRefSingleton {
 public:
  JavaVM* jvm;

  jclass Object;

  jclass String;
  jstring EmptyString;
  jobjectArray EmptyCandidateArray;

  jclass Integer;
  jmethodID IntegerInit;

  jclass Boolean;
  jmethodID BooleanInit;

  jclass Rime;
  jmethodID HandleRimeMessage;

  jclass CandidateProto;
  jmethodID CandidateProtoInit;

  jclass CommitProto;
  jmethodID CommitProtoInit;

  jclass ContextProto;
  jmethodID ContextProtoInit;

  jclass CompositionProto;
  jmethodID CompositionProtoInit;

  jclass StatusProto;
  jmethodID StatusProtoInit;

  jclass RimeResponse;
  jmethodID RimeResponseInit;

  jclass CandidatesPaged;
  jmethodID CandidatesPagedInit;

  jclass CandidatesBulk;
  jmethodID CandidatesBulkInit;

  jclass SchemaListItem;
  jmethodID SchemaListItemInit;

  jclass KeyEvent;
  jmethodID KeyEventInit;

  explicit GlobalRefSingleton(JavaVM* jvm_) : jvm(jvm_) {
    JNIEnv* env;
    jvm->AttachCurrentThread(&env, nullptr);

    auto findGlobalClass = [env](const char* name) -> jclass {
      jclass local = env->FindClass(name);
      jclass global = reinterpret_cast<jclass>(env->NewGlobalRef(local));
      env->DeleteLocalRef(local);
      return global;
    };

    Object = findGlobalClass("java/lang/Object");

    String = findGlobalClass("java/lang/String");

    Integer = findGlobalClass("java/lang/Integer");
    IntegerInit = env->GetMethodID(Integer, "<init>", "(I)V");

    Boolean = findGlobalClass("java/lang/Boolean");
    BooleanInit = env->GetMethodID(Boolean, "<init>", "(Z)V");

    Rime = findGlobalClass("com/osfans/trime/core/Rime");
    HandleRimeMessage = env->GetStaticMethodID(Rime, "handleRimeMessage",
                                               "(I[Ljava/lang/Object;)V");

    CandidateProto = findGlobalClass("com/osfans/trime/core/CandidateProto");
    CandidateProtoInit = env->GetMethodID(
        CandidateProto, "<init>",
        "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)V");

    {
      jstring emptyStr = env->NewStringUTF("");
      EmptyString = reinterpret_cast<jstring>(env->NewGlobalRef(emptyStr));
      env->DeleteLocalRef(emptyStr);
    }
    {
      jobjectArray emptyArr = env->NewObjectArray(0, CandidateProto, nullptr);
      EmptyCandidateArray =
          reinterpret_cast<jobjectArray>(env->NewGlobalRef(emptyArr));
      env->DeleteLocalRef(emptyArr);
    }

    CommitProto = findGlobalClass("com/osfans/trime/core/CommitProto");
    CommitProtoInit =
        env->GetMethodID(CommitProto, "<init>", "(Ljava/lang/String;)V");

    ContextProto = findGlobalClass("com/osfans/trime/core/ContextProto");
    ContextProtoInit =
        env->GetMethodID(ContextProto, "<init>",
                         "(Lcom/osfans/trime/core/CompositionProto;Ljava/lang/"
                         "String;I)V");

    CompositionProto = findGlobalClass("com/osfans/trime/core/CompositionProto");
    CompositionProtoInit =
        env->GetMethodID(CompositionProto, "<init>",
                         "(IIIILjava/lang/String;Ljava/lang/String;)V");

    StatusProto = findGlobalClass("com/osfans/trime/core/StatusProto");
    StatusProtoInit =
        env->GetMethodID(StatusProto, "<init>",
                         "(Ljava/lang/String;Ljava/lang/String;ZZZZZZZ)V");

    RimeResponse = findGlobalClass("com/osfans/trime/core/RimeResponse");
    RimeResponseInit = env->GetMethodID(
        RimeResponse, "<init>",
        "(Lcom/osfans/trime/core/CommitProto;Lcom/osfans/trime/core/"
        "CompositionProto;Lcom/osfans/trime/core/Candidates;"
        "Lcom/osfans/trime/core/StatusProto;)V");

    CandidatesPaged = findGlobalClass("com/osfans/trime/core/Candidates$Paged");
    CandidatesPagedInit =
        env->GetMethodID(CandidatesPaged, "<init>",
                         "(ZZZI[Lcom/osfans/trime/core/CandidateProto;)V");

    CandidatesBulk = findGlobalClass("com/osfans/trime/core/Candidates$Bulk");
    CandidatesBulkInit =
        env->GetMethodID(CandidatesBulk, "<init>",
                         "(II[Lcom/osfans/trime/core/CandidateProto;)V");

    SchemaListItem = findGlobalClass("com/osfans/trime/core/SchemaItem");
    SchemaListItemInit = env->GetMethodID(
        SchemaListItem, "<init>", "(Ljava/lang/String;Ljava/lang/String;)V");

    KeyEvent = findGlobalClass("com/osfans/trime/core/RimeKeyEvent");
    KeyEventInit =
        env->GetMethodID(KeyEvent, "<init>", "(IILjava/lang/String;)V");
  }

  [[nodiscard]] JEnv AttachEnv() const { return JEnv(jvm); }
};

extern GlobalRefSingleton* GlobalRef;

class FastJString {
 private:
  JNIEnv* env_;
  jstring jstring_;
  bool ownsLocal_;

 public:
  FastJString(JNIEnv* env, const char* chars) : env_(env) {
    if (!chars || chars[0] == '\0') {
      jstring_ = GlobalRef->EmptyString;
      ownsLocal_ = false;
    } else {
      jstring_ = utf8ToJString(env, chars, std::strlen(chars));
      ownsLocal_ = true;
    }
  }

  FastJString(JNIEnv* env, const std::string& str) : env_(env) {
    if (str.empty()) {
      jstring_ = GlobalRef->EmptyString;
      ownsLocal_ = false;
    } else {
      jstring_ = utf8ToJString(env, str.data(), str.size());
      ownsLocal_ = true;
    }
  }

  ~FastJString() {
    if (ownsLocal_ && jstring_) env_->DeleteLocalRef(jstring_);
  }

  FastJString(const FastJString&) = delete;
  FastJString& operator=(const FastJString&) = delete;

  operator jstring() const { return jstring_; }

  jstring operator*() const { return jstring_; }
};
