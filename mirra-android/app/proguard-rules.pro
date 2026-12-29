# Release shrinking (R8). Libraries with their own consumer rules (OkHttp, Credential Manager,
# Google ID) need nothing here.

# Razorpay Checkout (rules from Razorpay's Android integration guide): its WebView bridge and the
# onPayment* callbacks that MainActivity implements.
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keepattributes JavascriptInterface
-keepattributes *Annotation*
-dontwarn com.razorpay.**
-keep class com.razorpay.** { *; }
-dontwarn com.cashfree.**
-keep class com.cashfree.** { *; }
-optimizations !method/inlining/*
-keepclasseswithmembers class * {
    public void onPayment*(...);
}

# Readable crash stack traces from Play Console (upload the mapping file it asks for).
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
