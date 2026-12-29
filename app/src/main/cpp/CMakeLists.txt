cmake_minimum_required(VERSION 3.22.1)
project(bench CXX)
add_library(bench SHARED jni.cpp)
target_link_libraries(bench PRIVATE android EGL GLESv3)
target_compile_features(bench PRIVATE cxx_std_17)
# ffp-contract=off: every phone does the math in exactly the same steps, so the answers can be checked.
target_compile_options(bench PRIVATE -O2 -ffp-contract=off -Wall -Wextra)
