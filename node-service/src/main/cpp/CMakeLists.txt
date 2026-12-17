cmake_minimum_required(VERSION 3.22.1)
project(nodejni CXX)

add_library(nodejni SHARED nodejni.cpp)

target_include_directories(nodejni PRIVATE ${NODE_INCLUDE_DIR}/node)

# 预编译的 Node 运行时（nodejs-mobile）
add_library(libnode SHARED IMPORTED)
set_target_properties(libnode PROPERTIES
        IMPORTED_LOCATION ${NODE_LIB_DIR}/${ANDROID_ABI}/libnode.so)

find_library(log-lib log)

target_link_libraries(nodejni libnode ${log-lib} android)
