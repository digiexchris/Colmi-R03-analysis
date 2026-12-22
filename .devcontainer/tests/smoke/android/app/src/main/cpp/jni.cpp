#include <jni.h>

#include "add.hpp"

extern "C" JNIEXPORT jint JNICALL Java_dev_fossring_smoke_MainActivity_add(JNIEnv* /*env*/, jobject /*self*/, jint a,
                                                                          jint b)
{
    return smoke::add(a, b);
}
