plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

// On-device LLM runtime: llama.cpp (MIT) behind a small JNI bridge. Used by the AI director.
android {
    namespace = "com.toonmaker.llm"
    compileSdk = 36
    defaultConfig {
        minSdk = 29
        // 64-bit only: a 0.5 GB model is not practical on 32-bit phones (the app falls back to the rule-based director there).
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        externalNativeBuild {
            cmake {
                arguments += listOf(
                    "-DANDROID_STL=c++_shared",
                    "-DCMAKE_BUILD_TYPE=Release",
                    "-DBUILD_SHARED_LIBS=ON",
                    "-DGGML_NATIVE=OFF",
                    "-DGGML_BACKEND_DL=ON",
                    "-DGGML_CPU_ALL_VARIANTS=ON",
                    "-DGGML_LLAMAFILE=OFF",
                    "-DGGML_OPENMP=OFF",
                )
            }
        }
        consumerProguardFiles("consumer-rules.pro")
    }
    ndkVersion = "28.2.13676358"
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.22.1" } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}
