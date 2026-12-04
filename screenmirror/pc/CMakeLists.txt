cmake_minimum_required(VERSION 3.15)
project(mirrorview CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

add_executable(mirrorview WIN32 src/main.cpp)
target_compile_definitions(mirrorview PRIVATE UNICODE _UNICODE)
if (MSVC)
    target_compile_options(mirrorview PRIVATE /W3 /EHsc /utf-8)
endif()
# windowscodecs = WIC (PNG decode), built into Windows; no external dependency.
target_link_libraries(mirrorview PRIVATE ws2_32 shlwapi user32 gdi32 windowscodecs ole32)
