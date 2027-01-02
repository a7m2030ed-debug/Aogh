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

# لا تغيير لأسماء الصنفات أبداً: مكتبات البثّ (Chromecast وMediaRouter) تجد
# بعض صنفاتها بأسمائها، وتغييرها كان أوقف البثّ إلى تلفزيون TCL. التحسين
# والحذف يبقيان لبقية التطبيق، وهما ما يسرّع Compose.
-dontobfuscate

# البثّ إلى التلفزيون (Chromecast وDLNA وعكس الشاشة) ومكتباته كما هي تماماً
-keep class com.koratime.cast.** { *; }
-keep class com.koratime.channels.** { *; }
-keep class com.google.android.gms.cast.** { *; }
-keep class com.google.android.gms.internal.cast.** { *; }
-keep class com.google.android.gms.internal.cast_tv.** { *; }
-keep class androidx.mediarouter.** { *; }
-keep class androidx.media3.** { *; }
-dontwarn com.google.android.gms.**
-dontwarn androidx.media3.**

# خدمات Google Play كلها كما هي: إطار Cast يحمّل جزءاً من شيفرته من تطبيق
# الخدمات نفسه (Dynamite) وينادي صنفاتنا وصنفات المكتبة بطرق لا يراها R8.
# منذ تشغيل R8 لم يعد التطبيق يرى تلفزيون Google TV كجهاز Chromecast.
-keep class com.google.android.gms.** { *; }
-keep interface com.google.android.gms.** { *; }
-keep class com.google.android.datatransport.** { *; }
-keep class androidx.appcompat.app.** { *; }
-keep class androidx.fragment.app.** { *; }
