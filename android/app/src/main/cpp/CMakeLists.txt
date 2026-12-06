cmake_minimum_required(VERSION 3.22)
project(nelah C)
add_library(nelah SHARED jni.c spawn.c)
target_compile_options(nelah PRIVATE -Wall -Wextra -O2)
