# VulnSpace Proguard Rules for R8 release shrinking and obfuscation

# Suppress known missing optional references from Ktor & SLF4J on Android
-dontwarn java.lang.management.ManagementFactory
-dontwarn java.lang.management.RuntimeMXBean
-dontwarn org.slf4j.impl.StaticLoggerBinder

# KotlinX Serialization
-keepattributes *Annotation*,InnerClasses,Signature
-dontnote kotlinx.serialization.SerializationKt
-keepclassmembers class * {
    *** Companion;
}
-keepclasseswithmembers class * {
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclassmembers class * {
    @kotlinx.serialization.Serializable <fields>;
}
-keep @kotlinx.serialization.Serializable class * { *; }

# Supabase and Ktor Client
-keep class io.github.jan.supabase.** { *; }
-keep interface io.github.jan.supabase.** { *; }
-keep class io.ktor.** { *; }
-keep interface io.ktor.** { *; }

# VulnSpace Domain and Data Models
-keep class com.vulnspace.app.domain.model.** { *; }
-keep class com.vulnspace.app.data.** { *; }

# AndroidX Security Crypto & Keystore
-keep class androidx.security.crypto.** { *; }
