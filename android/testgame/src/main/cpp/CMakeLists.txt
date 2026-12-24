cmake_minimum_required(VERSION 3.16)
project(MidFrameTestGame CXX)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

add_subdirectory(../../../../.. midframe)

add_library(testgame SHARED game.cpp)
target_compile_options(testgame PRIVATE -Wall -Wextra)
target_link_libraries(testgame PRIVATE midframe_engine EGL GLESv3 android log)
