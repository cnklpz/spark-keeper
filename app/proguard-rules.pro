# 发布版开启了代码压缩。目前没有用到反射或 JS 接口（WebView 没有 addJavascriptInterface），
# WorkManager、Compose、协程都自带规则，这里不需要额外配置。
# 崩溃时保留行号，方便看日志。
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
