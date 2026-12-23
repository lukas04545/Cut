# JNA and Vosk look these up by name from native code.
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-keep class org.vosk.** { *; }
-dontwarn java.awt.**

# Desktop-only classes referenced by the Anthropic SDK's dependencies.
-dontwarn com.sun.net.httpserver.**
-dontwarn java.lang.management.**
-dontwarn javax.management.**
