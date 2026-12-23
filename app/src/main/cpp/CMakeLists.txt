cmake_minimum_required(VERSION 3.22.1)
project("denoise_engine")

add_library(denoise_engine SHARED denoise_engine.cpp)
find_library(log-lib log)
target_link_libraries(denoise_engine ${log-lib})
