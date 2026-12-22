# 各依赖自带的规则（Retrofit、OkHttp、Room、kotlinx.serialization、Coil、Compose）已经够用，这里只写应用自己的。

# 崩溃日志里保留行号
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Gson 按字段名反射读写
-keepattributes Signature,*Annotation*
-keepclassmembers class info.free.scp.bean.** { <init>(); <fields>; }
-keep,allowobfuscation class info.free.scp.bean.**
