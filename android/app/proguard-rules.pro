# Project-specific R8/ProGuard rules for the minified release build (tasks 15.1 / design D20).
#
# Minimal, evidence-based keep rules. The Compose, Room, Paging, DataStore, OkHttp and
# kotlinx-serialization runtime artifacts ship their own consumer rules; the entries below only
# cover what this app's own reflection/serialization surface actually needs.

# --- kotlinx.serialization: keep our @Serializable wire/model DTOs and generated serializers ---
-keepattributes *Annotation*, InnerClasses, Signature
-keep @kotlinx.serialization.Serializable class com.dunodoge.flowpage.** { *; }
-keepclassmembers class com.dunodoge.flowpage.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclasseswithmembers class com.dunodoge.flowpage.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# --- Room: generated DAO/database impls are referenced directly; keep enum value helpers used by
# Room converters if any are resolved reflectively. Room's consumer rules cover the rest. ---
-keepclassmembers enum com.dunodoge.flowpage.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Silence optional-dependency notes from OkHttp's platform probe on the Android runtime.
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**