# 应用 ProGuard / R8 规则。
# Compose / AndroidX 自带 consumer rules,这里通常不需要额外配置。
# 如果反射访问的 model 在 release 里被混淆,加 @Keep 或在这里 -keep。
