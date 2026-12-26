# Keep kotlinx.serialization models & descriptors across core modules
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.aether.core.**$$serializer { *; }
-keepclassmembers class com.aether.core.** {
    *** Companion;
}
-keepclasseswithmembers class com.aether.core.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Keep Android services & application entry point
-keep class com.aether.agent.AetherApplication { *; }
-keep class com.aether.agent.service.AetherAccessibilityService { *; }
-keep class com.aether.agent.service.SkydiveHudService { *; }
-keep class com.aether.agent.service.FloatingAssistantService { *; }
