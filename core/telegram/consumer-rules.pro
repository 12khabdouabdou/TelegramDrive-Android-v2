# TDLib JNI reflection — must be kept (official org.drinkless.tdlib package)
-keep class org.drinkless.tdlib.** { *; }

# Native method signatures
-keepclasseswithmembernames class * {
    native <methods>;
}
