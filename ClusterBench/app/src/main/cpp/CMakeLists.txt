cmake_minimum_required(VERSION 3.22.1)
project(clusterbench LANGUAGES CXX)
add_library(clusterbench SHARED bench.cpp ray.cpp)
target_compile_features(clusterbench PRIVATE cxx_std_17)
target_compile_options(clusterbench PRIVATE -O3 -Wall -Wextra -fno-fast-math)

target_link_libraries(clusterbench PRIVATE vulkan)
