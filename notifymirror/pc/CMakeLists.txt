cmake_minimum_required(VERSION 3.15)
project(notifyview CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

add_executable(notifyview WIN32 src/main.cpp)
target_compile_definitions(notifyview PRIVATE UNICODE _UNICODE)
if (MSVC)
    target_compile_options(notifyview PRIVATE /W3 /EHsc /utf-8)
endif()
target_link_libraries(notifyview PRIVATE ws2_32 comctl32 shlwapi user32 gdi32)
