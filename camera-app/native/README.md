# allaunch

A tiny launcher used by background mode (currently switched off). It starts a program fully
detached from the AlphaLink camera app, so the program keeps running after the app exits.

```
allaunch LOGFILE PROGRAM [ARGS...]
```

The camera runs Linux 3.0, older than most toolchains target, so it's built as a static binary
against musl. With [zig](https://ziglang.org):

```sh
zig cc -target arm-linux-musleabi -mcpu=cortex_a5 -static -Os -s allaunch.c -o ../assets/allaunch
```

`camera-app/build.sh` does this for you when zig is installed; otherwise it packages the
prebuilt `assets/allaunch`.
