////////////////////////////////////////////////////////////////
// Minimal SBT-JNI Zig Project                                //
//                                                            //
// All settings required by sbt-jni have been marked so,      //
// please add/modify/remove settings to build your library.   //
// Requires Zig 0.17 (the build system API changes between    //
// releases). Run `zig init` to add a build.zig.zon if the    //
// library needs package dependencies.                        //
////////////////////////////////////////////////////////////////

const std = @import("std");

pub fn build(b: *std.Build) void {
    const target = b.standardTargetOptions(.{});
    // sbt-jni passes -Doptimize=ReleaseFast by default
    const optimize = b.standardOptimizeOption(.{});

    // Find JNI headers, sbt-jni sets JAVA_HOME if it is not already set
    const java_home = b.option([]const u8, "java_home", "JDK location, used to find the JNI headers") orelse
        b.graph.environ_map.get("JAVA_HOME") orelse
        @panic("JNI headers not found: set JAVA_HOME or pass -Djava_home=<path to JDK>");

    const os_include = switch (target.result.os.tag) {
        .macos => "darwin",
        .windows => "win32",
        .linux => "linux",
        .freebsd => "freebsd",
        else => @panic("unsupported os: JNI headers location unknown"),
    };

    // Expose jni.h as the `jni` module: `const jni = @import("jni");`
    const jni_h = b.addTranslateC(.{
        .root_source_file = b.addWriteFiles().add("jni.h", "#include <jni.h>\n"),
        .target = target,
        .optimize = optimize,
    });
    jni_h.addSystemIncludePath(.{ .cwd_relative = b.pathJoin(&.{ java_home, "include" }) });
    jni_h.addSystemIncludePath(.{ .cwd_relative = b.pathJoin(&.{ java_home, "include", os_include }) });

    // (required by sbt-jni) build a dynamic library and install it,
    // sbt-jni picks up every shared library from the install prefix
    const lib = b.addLibrary(.{
        .name = "{{project}}",
        .linkage = .dynamic,
        .root_module = b.createModule(.{
            .root_source_file = b.path("src/library.zig"),
            .target = target,
            .optimize = optimize,
            .imports = &.{.{ .name = "jni", .module = jni_h.createModule() }},
        }),
    });
    b.installArtifact(lib);
}
