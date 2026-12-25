# Release builds must not log addresses, amounts, keys or node responses. Strip every android.util.Log call. R8 removes the call and, when the
# arguments have no other use, the string building that fed it.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
    public static int w(...);
    public static int e(...);
    public static int wtf(...);
    public static int println(...);
}

# Reproducible builds: from the same input R8 narrows the last parameter of emitAbort and of its
# accessor sometimes to Continuation, sometimes to ContinuationImpl. Without optimization both keep
# the declared type.
-keepclassmembers,allowshrinking,allowobfuscation class kotlinx.coroutines.flow.FlowKt__LimitKt {
    *** *emitAbort*(...);
}
