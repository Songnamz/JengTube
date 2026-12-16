# Code shrinking (R8) removes what nothing seems to use. Code reached by name at run time has to be listed
# here, or it fails only when the app runs. Based on the NewPipe app's rules.

# Keep names and line numbers, so error reports stay readable.
-dontobfuscate
-keepattributes SourceFile,LineNumberTable

# NewPipeExtractor: time-ago patterns are found by name, and FilteredSearchExtractor sets a private field.
# Kept whole: it's what breaks most often, and it isn't what makes the app big.
-keep class org.schabi.newpipe.extractor.** { *; }

# Rhino runs YouTube's player JavaScript, and finds much of itself by name.
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.** { *; }
-dontwarn org.mozilla.javascript.**
-dontwarn javax.script.**
-dontwarn jdk.dynalink.**
-dontwarn java.beans.**

# Protobuf reads its messages' fields by name.
-keepclassmembers class * extends com.google.protobuf.GeneratedMessageLite { <fields>; }

# Called from web pages (web player, PoToken generator).
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# Optional parts of libraries that aren't in the app.
-dontwarn com.google.re2j.**
-dontwarn org.jspecify.annotations.**
