cmake_minimum_required(VERSION 3.15)
project(pcpanel CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# A Windows GUI app (uses wWinMain, not main).
add_executable(pcpanel WIN32 src/main.cpp)

# Build as Unicode so resource macros (IDC_ARROW, etc.) are the wide versions.
target_compile_definitions(pcpanel PRIVATE UNICODE _UNICODE)

if (MSVC)
    target_compile_options(pcpanel PRIVATE /W3 /EHsc /utf-8)
endif()

target_link_libraries(pcpanel PRIVATE ws2_32 comctl32 comdlg32 shlwapi user32 gdi32)
