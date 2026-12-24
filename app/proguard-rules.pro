-keepattributes SourceFile,LineNumberTable,*Annotation*,Signature,InnerClasses,EnclosingMethod,RuntimeVisibleAnnotations,AnnotationDefault

# Preserve InnerTubeX & QuackJS classes and serialization models
-keep class com.metrolist.innertubex.** { *; }
-keep class com.metrolist.quackjs.** { *; }

# Keep BotGuard WebView @JavascriptInterface callbacks
-keepclassmembers class com.mytube.app.data.potoken.BotGuardPoTokenMinter {
    @android.webkit.JavascriptInterface <methods>;
}
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# Rules for NewPipeExtractor & Mozilla Rhino JS engine
-keep class org.schabi.newpipe.extractor.** { *; }
-keep class org.mozilla.javascript.* { *; }
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.javascript.engine.** { *; }
-keep class org.mozilla.classfile.ClassFileWriter
-dontwarn org.mozilla.javascript.JavaToJSONConverters
-dontwarn org.mozilla.javascript.tools.**
-keep class javax.script.** { *; }
-dontwarn javax.script.**
-keep class jdk.dynalink.** { *; }
-dontwarn jdk.dynalink.**
-keep class org.ocpsoft.prettytime.i18n.Resources* { *; }

# Protobuf Lite (used by NewPipeExtractor)
-keepclassmembers class * extends com.google.protobuf.GeneratedMessageLite {
    <fields>;
}

# kotlinx.serialization
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.mytube.app.**$$serializer { *; }
-keepclassmembers class com.mytube.app.** {
    *** Companion;
}
-keepclasseswithmembers class com.mytube.app.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Ktor & OkHttp
-dontwarn java.lang.management.**
-dontwarn kotlin.reflect.full.**
-dontwarn kotlin.reflect.jvm.**
-dontwarn io.ktor.**
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn org.slf4j.**
