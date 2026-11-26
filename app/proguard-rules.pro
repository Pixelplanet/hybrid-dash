# Keep kotlinx.serialization serializers & Car App Service entry points intact if R8 is enabled.
-keepattributes *Annotation*
-keepclassmembers class com.tomwi.hybriddash.core.profile.** {
    *;
}
-keep class com.tomwi.hybriddash.core.profile.**$Companion {
    kotlinx.serialization.KSerializer serializer();
}

-keep class com.tomwi.hybriddash.auto.HybridCarAppService {
    <init>();
}
-keep class com.tomwi.hybriddash.HybridApp {
    <init>();
}
