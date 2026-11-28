-keep class com.weartak.plugin.** { *; }
-dontwarn kotlinx.parcelize.Parcelize
-keep class net.marshalwatch.core.** { *; }
# kotlinx-serialization (protobuf IPC + persisted files)
-keepattributes *Annotation*, InnerClasses, Signature, EnclosingMethod
-keepclassmembers class net.marshalwatch.** { *** Companion; }
-keepclasseswithmembers class net.marshalwatch.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class net.marshalwatch.**$$serializer { *; }
-keep class net.marshalwatch.cot.model.** { *; }
-keepclassmembers enum net.marshalwatch.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
