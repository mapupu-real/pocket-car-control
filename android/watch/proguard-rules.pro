# 保留历史兼容组件别名入口
-keep public class com.garage.watchcontrol.** { *; }
-keep public class com.garage.bandcontrol.** { *; }

# 保留行号与脱敏源文件名以便崩溃日志定位
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
