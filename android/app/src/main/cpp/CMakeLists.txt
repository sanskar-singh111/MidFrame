cmake_minimum_required(VERSION 3.16)
project(MidFrameApp CXX)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

add_subdirectory(../../../../.. midframe)

add_library(midframe_app SHARED app.cpp)
target_compile_options(midframe_app PRIVATE -Wall -Wextra)
target_link_libraries(midframe_app PRIVATE midframe_engine EGL android log)
