const std = @import("std");
const jni = @import("jni");

export fn Java_simplezig_Adder_plus(env: *jni.JNIEnv, this: jni.jobject, term: jni.jint) callconv(.c) jni.jint {
    const cls = env.*.*.GetObjectClass.?(env, this);
    const fid = env.*.*.GetFieldID.?(env, cls, "base", "I");
    const base = env.*.*.GetIntField.?(env, this, fid);
    std.debug.print("Printing from zig library. base: {d}\n", .{base});
    std.debug.print("Printing from zig library. term: {d}\n", .{term});
    return base + term;
}
