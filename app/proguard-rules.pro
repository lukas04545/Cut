# JNA and Vosk look these up by name from native code.
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-keep class org.vosk.** { *; }
-dontwarn java.awt.**

# LiteRT-LM's native code creates and reads these by name.
-keep class com.google.ai.edge.litertlm.** { *; }

# Desktop-only classes referenced by the Anthropic SDK's dependencies.
-dontwarn com.sun.net.httpserver.**
-dontwarn java.lang.management.**
-dontwarn javax.management.**

# ML Kit creates these by name, but its own rules leave out the constructors, which R8 then strips.
-keep class * implements com.google.firebase.components.ComponentRegistrar { <init>(); }
-keep class com.google.android.gms.dynamite.descriptors.** { *; }
-keep class com.google.mlkit.vision.face.bundled.** { *; }
