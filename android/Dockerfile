# 可选:Docker 内构建 APK —— 零本机依赖,适合 CI 或想完全隔离的场景。
#
# 用法:
#   docker build -t trimshot-android-build .
#   docker run --rm -v "$(pwd):/work" trimshot-android-build ./gradlew :app:assembleRelease
#
# 产物:./app/build/outputs/apk/release/app-release.apk(挂载卷写回本机)
#
# 镜像基于 eclipse-temurin JDK 21 + Android cmdline-tools + 必需 SDK 组件。
# 首次 build ~5 分钟 + ~3 GB 镜像;之后增量复用层。

FROM eclipse-temurin:21-jdk-jammy

ENV ANDROID_HOME=/opt/android-sdk \
    ANDROID_SDK_ROOT=/opt/android-sdk \
    PATH=/opt/android-sdk/cmdline-tools/latest/bin:/opt/android-sdk/platform-tools:$PATH

# Android cmdline-tools(Linux 版)。
RUN apt-get update && apt-get install -y --no-install-recommends \
        curl unzip ca-certificates \
    && rm -rf /var/lib/apt/lists/* \
    && mkdir -p $ANDROID_HOME/cmdline-tools \
    && curl -fsSL https://dl.google.com/android/repository/commandlinetools-linux-13114758_latest.zip \
       -o /tmp/cmdline-tools.zip \
    && unzip -q /tmp/cmdline-tools.zip -d $ANDROID_HOME/cmdline-tools \
    && mv $ANDROID_HOME/cmdline-tools/cmdline-tools $ANDROID_HOME/cmdline-tools/latest \
    && rm /tmp/cmdline-tools.zip

# 装编译所需组件 + 接受 license。
RUN yes | sdkmanager --licenses > /dev/null \
    && sdkmanager \
        "platform-tools" \
        "platforms;android-35" \
        "build-tools;35.0.0"

WORKDIR /work

# 默认入口:把后续命令(./gradlew ...)透传给 shell。
ENTRYPOINT ["/bin/bash", "-c"]
CMD ["./gradlew --no-daemon :app:assembleRelease"]
