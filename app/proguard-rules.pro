# WebRTC usa JNI y reflexión: no se puede renombrar ni quitar.
-keep class org.webrtc.** { *; }
-keepclasseswithmembernames class * { native <methods>; }
-dontwarn org.webrtc.**
