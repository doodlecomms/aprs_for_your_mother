# Optional Hamlib rig control (CAT frequency and PTT over a USB serial adapter such as a Digirig).
# libhamlib.so (LGPL-2.1-or-later) is prebuilt by hamlib/build-hamlib-android.sh into jniLibs; this builds
# only the small JNI bridge (rig-hamlib.c, adapted from Rattlegram Plus Plus, 0BSD) that links against it.
cmake_minimum_required(VERSION 3.18.1)
project("xara-rig" C)
# No path of the machine it was built on inside the library (debug information carries them).
add_compile_options("-ffile-prefix-map=$ENV{HOME}=build")
# HAMLIB_JNILIBS is set by hamlib/build.gradle.kts (a jniLibs folder holding <abi>/libhamlib.so)
set(HAMLIB_SO ${HAMLIB_JNILIBS}/${ANDROID_ABI}/libhamlib.so)
if (NOT EXISTS ${HAMLIB_SO})
    message(FATAL_ERROR "no libhamlib.so at ${HAMLIB_SO}: set hamlib.jniLibs (see hamlib/build.gradle.kts)")
endif ()
if (EXISTS ${HAMLIB_SO})
    find_library(log-lib log)
    add_library(hamlib SHARED IMPORTED)
    set_target_properties(hamlib PROPERTIES IMPORTED_LOCATION ${HAMLIB_SO})
    add_library(xara-rig SHARED rig-hamlib.c)
    target_include_directories(xara-rig PRIVATE hamlib/include)
    target_link_libraries(xara-rig hamlib ${log-lib})
endif ()
