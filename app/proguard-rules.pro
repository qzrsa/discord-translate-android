# LSPosed 模块入口由 assets/xposed_init 指定，混淆不影响
-keep class io.github.qzrsa.dctranslate.ModuleEntry { *; }
-keep class io.github.qzrsa.dctranslate.hooks.** { *; }
-keep class io.github.qzrsa.dctranslate.core.** { *; }
-keep class io.github.qzrsa.dctranslate.translate.** { *; }
