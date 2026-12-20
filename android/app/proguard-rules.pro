# 保留小米穿戴本地 AAR 全部公开/回调接口、AIDL Stub 与内部实现类
-keep class com.xiaomi.xms.wearable.** { *; }
-dontwarn com.xiaomi.xms.wearable.**

# 保留历史兼容组件别名与通知监听、快捷磁贴子类（Manifest 直接引用）
-keep public class com.garage.bandcontrol.** { *; }
-keep public class com.otrong.carcontrol.phone.QuickTiles$* { *; }

# 保留行号与脱敏源文件名以便崩溃日志定位
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
