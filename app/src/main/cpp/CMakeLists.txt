cmake_minimum_required(VERSION 3.14)
project(luma_llama C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# 只构建推理所需的静态库，关闭测试、示例、服务端等可选组件。
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL OFF CACHE BOOL "" FORCE)
set(GGML_VULKAN OFF CACHE BOOL "" FORCE)
set(GGML_CUDA OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)

add_subdirectory(llama.cpp llama.cpp.build)

add_library(luma_llama SHARED luma_llama.cpp)
target_compile_options(luma_llama PRIVATE -O3 -fexceptions -frtti)
target_link_libraries(luma_llama PRIVATE llama)

# 静态链接的第三方库（如 openmp）不参与打包
set_target_properties(luma_llama PROPERTIES LINKER_LANGUAGE CXX)
