# Stand-alone check of the plugin's decoders, without OBS:
#   cmake -S tools/decode-test -B build_decode_test && cmake --build build_decode_test --config Release
#   build_decode_test\Release\decode-test.exe stream.ts
cmake_minimum_required(VERSION 3.20)
project(decode-test C)

set(SRC ${CMAKE_CURRENT_SOURCE_DIR}/../../src)
add_executable(decode-test decode-test.c ${SRC}/ts-demux.c)
if(WIN32)
  target_sources(decode-test PRIVATE ${SRC}/decoder-mf.c)
  target_link_libraries(decode-test PRIVATE mfplat mfuuid ole32)
else()
  find_package(PkgConfig REQUIRED)
  pkg_check_modules(FFMPEG REQUIRED IMPORTED_TARGET libavcodec libavutil)
  target_sources(decode-test PRIVATE ${SRC}/decoder-ffmpeg.c)
  target_link_libraries(decode-test PRIVATE PkgConfig::FFMPEG)
endif()
