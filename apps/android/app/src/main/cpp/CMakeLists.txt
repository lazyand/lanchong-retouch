cmake_minimum_required(VERSION 3.28)
project(lanchong_jni C CXX)
set(CMAKE_CXX_STANDARD 17)

# llama.cpp 源码路径：默认 third_party/llama.cpp，可用 -DLLAMA_SRC=/path/to/llama.cpp 覆盖
if(NOT DEFINED LLAMA_SRC)
  set(LLAMA_SRC ${CMAKE_CURRENT_LIST_DIR}/../../../../third_party/llama.cpp)
endif()
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_MTMD ON CACHE BOOL "" FORCE)
set(MTMD_VIDEO OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
set(GGML_CPU_REPACK OFF CACHE BOOL "" FORCE)
set(GGML_CPU_KLEIDIAI OFF CACHE BOOL "" FORCE)
# 目标机小米14 骁龙8Gen3(Cortex-X4/A720)：armv8.6 + dotprod + i8mm + fp16
set(GGML_CPU_ARM_ARCH "armv8.6-a+dotprod+i8mm+fp16" CACHE STRING "" FORCE)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
add_subdirectory(${LLAMA_SRC} build-llama)

# MNN 3.6.2 官方 Android 预编译 libMNN.so（arm64-v8a，CPU/OpenCL/Vulkan）
add_library(MNN SHARED IMPORTED)
set_target_properties(MNN PROPERTIES IMPORTED_LOCATION
    ${CMAKE_CURRENT_LIST_DIR}/../jniLibs/arm64-v8a/libMNN.so)

add_library(lanchong_jni SHARED engine_jni.cpp)
target_include_directories(lanchong_jni PRIVATE
    ${CMAKE_CURRENT_LIST_DIR}/include
    ${LLAMA_SRC}/include ${LLAMA_SRC}/ggml/include ${LLAMA_SRC}/tools/mtmd)
target_link_libraries(lanchong_jni PRIVATE llama mtmd MNN android log)
target_compile_options(lanchong_jni PRIVATE -O3)

# 16KB 页对齐（Android 15+）：防重编 native 库时丢失对齐
target_link_options(lanchong_jni PRIVATE -Wl,-z,max-page-size=16384)
