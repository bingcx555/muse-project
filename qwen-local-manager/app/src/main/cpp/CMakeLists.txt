cmake_minimum_required(VERSION 3.22.1)
project(localai_jni C CXX)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Only the inference libraries, no CLI / tests / server.
set(LLAMA_BUILD_TESTS    OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS    OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER   OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL           OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP          OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE          OFF CACHE BOOL "" FORCE)
# GGML_BACKEND_DL + GGML_CPU_ALL_VARIANTS are passed from Gradle:
# one .so per CPU variant, ggml picks the best the phone supports at runtime.

if(NOT EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/llama.cpp/CMakeLists.txt")
    message(FATAL_ERROR "llama.cpp not found. Run scripts/fetch-llama.sh first.")
endif()
add_subdirectory(llama.cpp)

add_library(localai_jni SHARED llama_jni.cpp)
target_include_directories(localai_jni PRIVATE
    llama.cpp/include
    llama.cpp/ggml/include)
target_compile_options(localai_jni PRIVATE -O3)
target_link_libraries(localai_jni llama ggml android log)
