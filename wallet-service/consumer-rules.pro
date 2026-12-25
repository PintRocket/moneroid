# Looked up by name from JNI (jni_gateway_transport.cpp, jni_bridge.cpp).
-keep class com.moneroid.wallet.nativebridge.NativeTransport {
    long[] call(byte[], byte[], byte[], byte[]);
}
-keepclasseswithmembernames,includedescriptorclasses class com.moneroid.wallet.nativebridge.** {
    native <methods>;
}
