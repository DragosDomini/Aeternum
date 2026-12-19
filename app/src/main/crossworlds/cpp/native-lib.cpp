
#include <jni.h>
#include <android/log.h>
#include <string>

#define LOG_TAG "Crossworlds"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)

extern "C"
JNIEXPORT jstring JNICALL
Java_com_cyndyr_crossworlds_MainActivity_nativeRuntimeVersion(
    JNIEnv* env,
    jobject /* thiz */
) {
    LOGI("Crossworlds native bridge initialized");

    const std::string version =
        "Crossworlds Native Bridge 0.1.0";

    return env->NewStringUTF(version.c_str());
}

