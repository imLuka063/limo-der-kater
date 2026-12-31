# Zeilennummern für lesbare Fehlerprotokolle behalten.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Netzwerkfreigaben (smbj + Bouncy Castle laden Klassen per Reflexion).
-keep class org.bouncycastle.jcajce.provider.** { *; }
-keep class org.bouncycastle.jce.provider.** { *; }
-keep class com.hierynomus.** { *; }
-keep class net.engio.mbassy.** { *; }
-dontwarn org.bouncycastle.**
-dontwarn com.hierynomus.**
-dontwarn net.engio.mbassy.**
-dontwarn javax.el.**
-dontwarn org.ietf.jgss.**
-dontwarn javax.security.auth.**
-dontwarn org.slf4j.**

# RTMP nutzt natives JNI.
-keep class io.antmedia.rtmp_client.** { *; }
