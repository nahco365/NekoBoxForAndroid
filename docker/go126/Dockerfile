ARG UBUNTU_IMAGE=ubuntu:latest
FROM ${UBUNTU_IMAGE}

# The MatsuriDayo gomobile fork still needs gotypesalias=0, removed in Go 1.27.
# Keep this on the tested Go 1.26 patch release until gomobile is updated.
ARG GO_VERSION=1.26.12
ARG GO_SHA256=625e6b3f7170876645a980a9c5813c1bba8b3182ba2d06f002b8dcbb599b9f1f
ARG CMDLINE_TOOLS_ZIP=commandlinetools-linux-11076708_latest.zip

# Gradle 8.10.2 / AGP 8.8.1 are built here with JDK 17, not host Java.
ENV DEBIAN_FRONTEND=noninteractive \
    JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 \
    ANDROID_HOME=/opt/android-sdk \
    ANDROID_SDK_ROOT=/opt/android-sdk \
    GOTOOLCHAIN=local \
    PATH=/usr/local/go/bin:/opt/android-sdk/cmdline-tools/latest/bin:/opt/android-sdk/platform-tools:${PATH}

RUN apt-get update \
    && apt-get install -y --no-install-recommends \
        ca-certificates curl git openjdk-17-jdk-headless unzip xz-utils \
    && rm -rf /var/lib/apt/lists/*

RUN curl -fL "https://go.dev/dl/go${GO_VERSION}.linux-amd64.tar.gz" -o /tmp/go.tar.gz \
    && echo "${GO_SHA256}  /tmp/go.tar.gz" | sha256sum -c - \
    && tar -C /usr/local -xzf /tmp/go.tar.gz \
    && rm /tmp/go.tar.gz

RUN mkdir -p "${ANDROID_HOME}/cmdline-tools" \
    && curl -fL "https://dl.google.com/android/repository/${CMDLINE_TOOLS_ZIP}" -o /tmp/cmdline-tools.zip \
    && unzip -q /tmp/cmdline-tools.zip -d "${ANDROID_HOME}/cmdline-tools" \
    && mv "${ANDROID_HOME}/cmdline-tools/cmdline-tools" "${ANDROID_HOME}/cmdline-tools/latest" \
    && rm /tmp/cmdline-tools.zip \
    && yes | sdkmanager --licenses >/dev/null \
    && sdkmanager "platform-tools" "platforms;android-35" "build-tools;35.0.1" "ndk;25.0.8775105"

# gomobile-matsuri is installed under GOPATH/bin by libcore/init.sh.
ENV GOPATH=/opt/gopath \
    PATH=/opt/gopath/bin:${PATH}

COPY build-in-container.sh /usr/local/bin/nb4a-build
# A Windows checkout may copy CRLF into the image; normalize the entry script.
RUN sed -i 's/\r$//' /usr/local/bin/nb4a-build && chmod +x /usr/local/bin/nb4a-build

WORKDIR /workspace/NekoBoxForAndroid-work
