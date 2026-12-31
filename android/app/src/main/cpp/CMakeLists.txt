cmake_minimum_required(VERSION 3.10)
project(liwoonode)

# Our JNI bridge.
add_library(native-lib SHARED native-lib.cpp)

# The prebuilt nodejs-mobile runtime (libnode.so) lives in jniLibs/<abi>/, placed
# there by the :app:fetchNodeMobile Gradle task. Headers are under cpp/nodejs-headers/.
add_library(libnode SHARED IMPORTED)
set_target_properties(libnode PROPERTIES
    IMPORTED_LOCATION ${CMAKE_SOURCE_DIR}/../jniLibs/${ANDROID_ABI}/libnode.so)

target_include_directories(native-lib PRIVATE
    ${CMAKE_SOURCE_DIR}/nodejs-headers/include/node)

find_library(log-lib log)
target_link_libraries(native-lib libnode ${log-lib})
