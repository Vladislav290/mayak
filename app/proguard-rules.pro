# Google code scanner + ML Kit: R8 was stripping the no-arg constructors of the component
# registrars (NoSuchMethodException: CommonComponentRegistrar.<init>), which crashed the scanner.
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.internal.mlkit_** { *; }
-keep class com.google.android.gms.vision.** { *; }
-keep class * implements com.google.firebase.components.ComponentRegistrar { <init>(); }
-keep class * implements com.google.mlkit.common.sdkinternal.ComponentDiscoveryService { <init>(); }
-dontwarn com.google.mlkit.**
# Shizuku
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }
-dontwarn rikka.shizuku.**
