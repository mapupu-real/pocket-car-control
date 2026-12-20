# 保留 libadb-android-bc 无线调试配对、传输通道与 PRNG JCA Provider 注册类
-keep class io.github.muntashirakon.adb.** { *; }
-dontwarn io.github.muntashirakon.adb.**

# 忽略 BouncyCastle 未使用的桌面端可选 JNDI/JSSE 类告警，交由 R8 按可达路径精简
-dontwarn org.bouncycastle.**
-dontwarn javax.naming.**

# 保留历史兼容组件别名入口
-keep public class com.garage.bandcontrol.** { *; }

# 保留行号与脱敏源文件名以便崩溃日志定位
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
