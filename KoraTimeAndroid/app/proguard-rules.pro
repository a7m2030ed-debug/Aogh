# دوال جسر يوتيوب تُنادى من JavaScript بأسمائها
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keepattributes JavascriptInterface

# مزوّد إعدادات البث يُذكر اسمه في AndroidManifest (meta-data) لا في الكود
-keep class com.koratime.cast.KTCastOptionsProvider { *; }

# أسماء الأخطاء في السجلّ مقروءة عند فحص المحاكي
-keepattributes SourceFile,LineNumberTable

# kotlinx.serialization: صنفاتنا ومحوّلاتها المولَّدة (القنوات والبيانات الحيّة)
-keepattributes RuntimeVisibleAnnotations,AnnotationDefault,InnerClasses,Signature
-keep @kotlinx.serialization.Serializable class com.koratime.** { *; }
-keep class com.koratime.**$$serializer { *; }
-keepclassmembers class com.koratime.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
