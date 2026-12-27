/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. https://mozilla.org/MPL/2.0/ */
#include <jni.h>

// Length-delimited UTF-16 preserves supplementary characters and native breaks.
jstring ds_classic_string(JNIEnv *env, const jchar *data, jint size) {
    return (*env)->NewString(env, data, size);
}
