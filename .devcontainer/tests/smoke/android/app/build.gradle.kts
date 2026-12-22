// SDK versions come from the image's pins (environment), so the smoke app
// always builds against exactly what the image installed.
fun pin(name: String): String = System.getenv(name) ?: error("$name is not set; run inside the ci image")

plugins {
    id("com.android.application")
}

android {
    namespace = "dev.fossring.smoke"
    compileSdk = pin("ANDROID_PLATFORM").removePrefix("android-").substringBefore('.').toInt()
    buildToolsVersion = pin("ANDROID_BUILD_TOOLS")
    ndkVersion = pin("ANDROID_NDK")

    defaultConfig {
        applicationId = "dev.fossring.smoke"
        minSdk = 29
        targetSdk = compileSdk
        versionCode = 1
        versionName = "1"
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
        externalNativeBuild {
            cmake {
                cppFlags += listOf("-std=c++23", "-fno-exceptions", "-fno-rtti")
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            // Use the image's CMake rather than downloading an SDK CMake package.
            version = pin("SMOKE_CMAKE_VERSION")
        }
    }
}
