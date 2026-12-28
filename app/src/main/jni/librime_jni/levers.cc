// SPDX-FileCopyrightText: 2015 - 2024 Rime community
//
// SPDX-License-Identifier: GPL-3.0-or-later

#include <rime_levers_api.h>

#include "jni-utils.h"
#include "objconv.h"

static RimeLeversApi* rime_get_levers_api() {
  RimeApi* api = rime_get_api();
  if (!api) return nullptr;
  RimeModule* module = api->find_module("levers");
  if (!module || !module->get_api) return nullptr;
  return reinterpret_cast<RimeLeversApi*>(module->get_api());
}

class SwitcherSettings {
 public:
  SwitcherSettings()
      : levers(rime_get_levers_api()),
        switcher(levers ? levers->switcher_settings_init() : nullptr) {
    if (levers && switcher) {
      levers->load_settings(reinterpret_cast<RimeCustomSettings*>(switcher));
    }
  }
  ~SwitcherSettings() {
    if (levers && switcher) {
      levers->custom_settings_destroy(
          reinterpret_cast<RimeCustomSettings*>(switcher));
    }
  }

  std::vector<SchemaItem> availableSchemas() {
    std::vector<SchemaItem> result;
    if (!levers || !switcher) return result;
    RimeSchemaList list{};
    if (levers->get_available_schema_list(switcher, &list)) {
      result = SchemaItem::fromCList(list);
      levers->schema_list_destroy(&list);
    }
    return result;
  }

  std::vector<SchemaItem> selectedSchemas() {
    std::vector<SchemaItem> result;
    if (!levers || !switcher) return result;
    RimeSchemaList list{};
    if (levers->get_selected_schema_list(switcher, &list)) {
      result = SchemaItem::fromCList(list);
      levers->schema_list_destroy(&list);
    }
    return result;
  }

  bool selectSchemas(const std::vector<std::string>& schemas) {
    if (!levers || !switcher) return false;
    auto length = schemas.size();
    std::vector<const char*> input(length);
    for (size_t i = 0; i < length; ++i) {
      input[i] = schemas[i].c_str();
    }
    bool result = levers->select_schemas(
        switcher, input.empty() ? nullptr : input.data(),
        static_cast<int>(length));
    if (result) {
      levers->save_settings(reinterpret_cast<RimeCustomSettings*>(switcher));
    }
    return result;
  }

 private:
  RimeLeversApi* levers;
  RimeSwitcherSettings* switcher;
};

extern "C" JNIEXPORT jobjectArray JNICALL
Java_com_osfans_trime_core_Rime_getAvailableRimeSchemaList(JNIEnv* env,
                                                           jclass /* thiz */) {
  SwitcherSettings switcher;
  return rimeSchemaListToJObjectArray(env, switcher.availableSchemas());
}

extern "C" JNIEXPORT jobjectArray JNICALL
Java_com_osfans_trime_core_Rime_getSelectedRimeSchemaList(JNIEnv* env,
                                                          jclass /* thiz */) {
  SwitcherSettings switcher;
  return rimeSchemaListToJObjectArray(env, switcher.selectedSchemas());
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_osfans_trime_core_Rime_selectRimeSchemas(JNIEnv* env,
                                                  jclass /* thiz */,
                                                  jobjectArray array) {
  SwitcherSettings switcher;
  return switcher.selectSchemas(stringArrayToStringVector(env, array));
}

extern "C" JNIEXPORT jobjectArray JNICALL
Java_com_osfans_trime_data_userdict_UserDictManager_getUserDictList(
    JNIEnv* env, jclass clazz) {
  std::vector<std::string> result;
  if (RimeLeversApi* levers = rime_get_levers_api()) {
    RimeUserDictIterator iter{};
    if (levers->user_dict_iterator_init(&iter)) {
      while (true) {
        auto name = levers->next_user_dict(&iter);
        if (!name) break;
        result.emplace_back(name);
      }
      levers->user_dict_iterator_destroy(&iter);
    }
  }
  return stringVectorToJStringArray(env, result);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_osfans_trime_data_userdict_UserDictManager_backupUserDict(
    JNIEnv* env, jclass clazz, jstring dict_name) {
  RimeLeversApi* levers = rime_get_levers_api();
  if (!levers) return JNI_FALSE;
  return levers->backup_user_dict(*CString(env, dict_name)) ? JNI_TRUE
                                                            : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_osfans_trime_data_userdict_UserDictManager_restoreUserDict(
    JNIEnv* env, jclass clazz, jstring snapshot_file) {
  RimeLeversApi* levers = rime_get_levers_api();
  if (!levers) return JNI_FALSE;
  return levers->restore_user_dict(*CString(env, snapshot_file)) ? JNI_TRUE
                                                                 : JNI_FALSE;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_osfans_trime_data_userdict_UserDictManager_exportUserDict(
    JNIEnv* env, jclass clazz, jstring dict_name, jstring text_file) {
  RimeLeversApi* levers = rime_get_levers_api();
  if (!levers) return -1;
  return levers->export_user_dict(*CString(env, dict_name),
                                  *CString(env, text_file));
}

extern "C" JNIEXPORT jint JNICALL
Java_com_osfans_trime_data_userdict_UserDictManager_importUserDict(
    JNIEnv* env, jclass clazz, jstring dict_name, jstring text_file) {
  RimeLeversApi* levers = rime_get_levers_api();
  if (!levers) return -1;
  return levers->import_user_dict(*CString(env, dict_name),
                                  *CString(env, text_file));
}
