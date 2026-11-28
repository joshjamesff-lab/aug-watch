-keep class com.weartak.plugin.** { *; }
-keep class net.marshalwatch.core.** { *; }
# kotlinx-serialization (protobuf IPC + persisted files)
-keepattributes *Annotation*, InnerClasses
-keepclassmembers class net.marshalwatch.** { *** Companion; }
-keepclasseswithmembers class net.marshalwatch.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class net.marshalwatch.**$$serializer { *; }
