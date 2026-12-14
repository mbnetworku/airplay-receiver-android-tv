cmake_minimum_required(VERSION 3.22.1)
project(airplayjni C CXX)

set(RPI   ${CMAKE_CURRENT_SOURCE_DIR}/../../../../rpiplay)
set(PLIST ${CMAKE_CURRENT_SOURCE_DIR}/../../../../libplist)

set(CMAKE_C_STANDARD 11)
set(CMAKE_C_FLAGS "${CMAKE_C_FLAGS} -w -fPIC -D_GNU_SOURCE")
set(CMAKE_CXX_FLAGS "${CMAKE_CXX_FLAGS} -w -fPIC")

find_package(openssl REQUIRED CONFIG)

# ---- libplist (reads/writes the Apple property lists AirPlay talks in) ----
file(GLOB PLIST_SRC ${PLIST}/src/*.c ${PLIST}/libcnary/node.c ${PLIST}/libcnary/node_list.c)
add_library(plist STATIC ${PLIST_SRC})
target_include_directories(plist PUBLIC ${PLIST}/include ${PLIST}/src ${PLIST}/libcnary/include)
target_compile_definitions(plist PRIVATE LIBPLIST_STATIC HAVE_STRNDUP HAVE_TM_TM_GMTOFF HAVE_TM_TM_ZONE
    HAVE_LOCALTIME_R HAVE_GMTIME_R HAVE_ATTRIBUTE_CONSTRUCTOR)
target_compile_definitions(plist PUBLIC LIBPLIST_STATIC)

# ---- AirPlay crypto/protocol helpers from RPiPlay ----
file(GLOB PLAYFAIR_SRC ${RPI}/lib/playfair/*.c)
add_library(playfair STATIC ${PLAYFAIR_SRC})
target_include_directories(playfair PUBLIC ${RPI}/lib/playfair)

file(GLOB LLHTTP_SRC ${RPI}/lib/llhttp/*.c)
add_library(llhttp STATIC ${LLHTTP_SRC})
target_include_directories(llhttp PUBLIC ${RPI}/lib/llhttp)

# ---- AAC-ELD decoder (fdk-aac, bundled with RPiPlay) ----
set(FDK ${RPI}/renderers/fdk-aac)
file(GLOB FDK_SRC
    ${FDK}/libAACdec/src/*.cpp ${FDK}/libFDK/src/*.cpp ${FDK}/libMpegTPDec/src/*.cpp
    ${FDK}/libPCMutils/src/*.cpp ${FDK}/libSBRdec/src/*.cpp ${FDK}/libSACdec/src/*.cpp
    ${FDK}/libSYS/src/*.cpp ${FDK}/libDRCdec/src/*.cpp ${FDK}/libArithCoding/src/*.cpp)
add_library(fdkaac STATIC ${FDK_SRC})
target_include_directories(fdkaac PUBLIC ${CMAKE_CURRENT_SOURCE_DIR}/stub
    ${FDK}/libAACdec/include ${FDK}/libAACdec/src ${FDK}/libFDK/include ${FDK}/libMpegTPDec/include
    ${FDK}/libMpegTPDec/src ${FDK}/libPCMutils/include ${FDK}/libSBRdec/include ${FDK}/libSBRdec/src
    ${FDK}/libSACdec/include ${FDK}/libSACdec/src ${FDK}/libSYS/include ${FDK}/libDRCdec/include
    ${FDK}/libDRCdec/src ${FDK}/libArithCoding/include)

# ---- RPiPlay's AirPlay server core, with Bonjour replaced by Android's NsdManager ----
file(GLOB AIRPLAY_SRC ${RPI}/lib/*.c)
list(FILTER AIRPLAY_SRC EXCLUDE REGEX "/dnssd\\.c$")
list(APPEND AIRPLAY_SRC ${CMAKE_CURRENT_SOURCE_DIR}/dnssd_android.c)
add_library(airplay STATIC ${AIRPLAY_SRC})
target_include_directories(airplay PUBLIC ${RPI}/lib)
target_compile_definitions(airplay PUBLIC OPENSSL_API_COMPAT=0x10101000L)
target_link_libraries(airplay playfair llhttp plist openssl::crypto log)

add_library(airplayjni SHARED airplay_jni.cpp)
target_link_libraries(airplayjni airplay fdkaac log)
