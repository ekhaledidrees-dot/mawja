# مكتبات AndroidX تحمل قواعدها معها. أضف هنا فقط ما يكسره R8 فعلًا، مع ذكر السبب.
# أسماء الأسطر تبقى ليُقرأ تقرير الانهيار بملف mapping.txt.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# يشغّلها app_process بالاسم من خارج التطبيق.
-keep class com.khaled.mawja.ShellMain { public static void main(java.lang.String[]); }

# مكتبات تُستدعى بالاسم أو من كود أصلي.
-keep class org.conscrypt.** { *; }
-dontwarn org.conscrypt.**
-keep class io.github.muntashirakon.crypto.** { *; }
-dontwarn org.bouncycastle.**
