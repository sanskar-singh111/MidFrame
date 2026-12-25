cmake_minimum_required(VERSION 3.16)
project(MidFrameApp CXX)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

add_subdirectory(../../../../.. midframe)

add_library(midframe_app SHARED app.cpp)
target_compile_options(midframe_app PRIVATE -Wall -Wextra)
# Marker and frame number reading, only for the live test and the game window.
option(MIDFRAME_LIVETEST "Build the live test functions" OFF)
if(MIDFRAME_LIVETEST)
    target_compile_definitions(midframe_app PRIVATE MIDFRAME_LIVETEST)
endif()
option(MIDFRAME_GAMEWINDOW "Another game draws at the same time, so MidFrame's work goes first on the GPU" OFF)
if(MIDFRAME_GAMEWINDOW)
    target_compile_definitions(midframe_app PRIVATE MIDFRAME_GAMEWINDOW)
endif()
target_link_libraries(midframe_app PRIVATE midframe_engine EGL android log)
