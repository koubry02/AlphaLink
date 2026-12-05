# alroot.so

Lets the AlphaLink camera app run a single command with the camera's privileges, by handing it
to a Sony system process over the camera's internal message bus (the same route OpenMemories
Tweak uses to run root commands). Used only as a fallback for installing an AlphaLink update sent
over Wi-Fi, when the camera's own installer is missing, and only when the user asks. No shell is opened on the network.

Freestanding: it calls only the camera's own `libosal_uipc.so` and the JNI function table, so it
carries no C library and loads under the camera's Android 2.3 linker. Built with zig:

```sh
JDK=/path/to/jdk8 ; T="-target arm-linux-musleabi -mcpu=cortex_a5"
# link-only stub so the .so records a dependency on the camera's libosal_uipc.so
zig cc $T -shared -nostdlib osal_uipc_stub.c -o libosal_uipc.so -Wl,-soname,libosal_uipc.so
zig cc $T -c -fPIC -Os -ffreestanding -fno-builtin -fno-unwind-tables \
    -fno-asynchronous-unwind-tables -I$JDK/include -I$JDK/include/linux alroot.c -o alroot.o
zig cc $T -shared -nostdlib -fPIC alroot.o -L. -losal_uipc \
    -o ../assets/alroot.so -Wl,-soname,libalroot.so -Wl,--export-dynamic
```

`camera-app/build.sh` rebuilds it when zig is installed; otherwise the prebuilt `assets/alroot.so`
is packaged.
