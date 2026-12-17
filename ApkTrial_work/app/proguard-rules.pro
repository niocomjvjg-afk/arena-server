# Preserve runtime metadata used by Kotlin/Compose and reflective diagnostics.
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod

# Keep APKTrial's own Compose UI/animation implementations intact in release builds.
# This intentionally favors reliable animation and settings behavior over a small size saving.
-keep class com.apktrial.app.ui.** { *; }

# Preserve Compose animation machinery from aggressive shrinking/optimization.
-keep class androidx.compose.animation.** { *; }
-keep class androidx.compose.animation.core.** { *; }
-keep class androidx.compose.ui.animation.** { *; }

# Preserve useful source names in crash diagnostics.
-renamesourcefileattribute SourceFile
-keepclassmembers class * {
    @androidx.compose.runtime.Composable <methods>;
}

# Gson serializes persisted AI provider keys and chat history by field name.
-keep class com.apktrial.app.ui.AiProviderKey { *; }
-keep class com.apktrial.app.ui.AiChatMessage { *; }
