# syntax=docker/dockerfile:1
#
# R03 Gesture Ring dev containers. Stages: base -> ci -> dev.
# Every version comes from pins.env through build args; nothing is pinned here.
# Build through compose.yaml (./dev build), which passes the args.

ARG UBUNTU_DIGEST

############################################################################
# base: pinned Ubuntu 26.04 with apt locked to a dated snapshot
############################################################################
FROM ubuntu:26.04@${UBUNTU_DIGEST} AS base

ARG UBUNTU_SNAPSHOT
ENV DEBIAN_FRONTEND=noninteractive \
    LANG=C.UTF-8 \
    LC_ALL=C.UTF-8
SHELL ["/bin/bash", "-o", "pipefail", "-c"]

# The image has no CA certificates and snapshot.ubuntu.com is HTTPS-only.
# Bootstrap ca-certificates from the release pocket, which never changes after
# release and is GPG-verified, then point every source at the snapshot.
RUN <<EOF
set -eux
rm -f /etc/apt/apt.conf.d/docker-clean
echo 'Binary::apt::APT::Keep-Downloaded-Packages "true";' > /etc/apt/apt.conf.d/keep-cache
mv /etc/apt/sources.list.d/ubuntu.sources /tmp/ubuntu.sources.orig
cat > /etc/apt/sources.list.d/bootstrap.sources <<SRC
Types: deb
URIs: http://archive.ubuntu.com/ubuntu/
Suites: resolute
Components: main
Signed-By: /usr/share/keyrings/ubuntu-archive-keyring.gpg
SRC
apt-get update
apt-get install -y --no-install-recommends ca-certificates
rm /etc/apt/sources.list.d/bootstrap.sources /tmp/ubuntu.sources.orig
cat > /etc/apt/sources.list.d/ubuntu.sources <<SRC
Types: deb
URIs: https://snapshot.ubuntu.com/ubuntu/${UBUNTU_SNAPSHOT}/
Suites: resolute resolute-updates resolute-backports resolute-security
Components: main universe restricted multiverse
Signed-By: /usr/share/keyrings/ubuntu-archive-keyring.gpg
SRC
rm -rf /var/lib/apt/lists/*
EOF

RUN --mount=type=cache,target=/var/cache/apt,sharing=locked \
    --mount=type=cache,target=/var/lib/apt/lists,sharing=locked <<EOF
set -eux
apt-get update
apt-get upgrade -y
apt-get install -y --no-install-recommends \
    bats ca-certificates ccache curl file git less locales python3 python3-venv \
    unzip xz-utils zstd
EOF

COPY --chmod=0755 scripts/fetch /usr/local/bin/fetch

WORKDIR /root

############################################################################
# ci: compilers, host build and test tools, static analysis, Android build
############################################################################
FROM base AS ci

# Host build and test tools from the snapshot. LLVM 22 is the newest in it.
RUN --mount=type=cache,target=/var/cache/apt,sharing=locked \
    --mount=type=cache,target=/var/lib/apt/lists,sharing=locked <<EOF2
set -eux
apt-get update
apt-get install -y --no-install-recommends \
    cmake ninja-build make gcc g++ gdb \
    clang-22 lld-22 llvm-22 clang-tidy-22 clang-format-22 clang-tools-22 \
    libc++-22-dev libc++abi-22-dev libclang-rt-22-dev \
    cppcheck libgtest-dev libgmock-dev gcovr binutils
for t in clang clang++ lld ld.lld clang-tidy clang-format run-clang-tidy llvm-cov llvm-profdata llvm-symbolizer llvm-objcopy llvm-size llvm-readelf; do
    ln -sf "/usr/bin/${t}-22" "/usr/local/bin/${t}"
done
EOF2

# Firmware compilers: Arm GNU Toolchain (release) and ATfE (second compiler).
ARG ARM_GNU_URL ARM_GNU_SHA256 ATFE_URL ATFE_SHA256
RUN <<EOF2
set -eux
fetch "$ARM_GNU_URL" "$ARM_GNU_SHA256" /tmp/arm-gnu.tar.xz
mkdir -p /opt/arm-gnu
tar -xJf /tmp/arm-gnu.tar.xz -C /opt/arm-gnu --strip-components=1
fetch "$ATFE_URL" "$ATFE_SHA256" /tmp/atfe.tar.xz
mkdir -p /opt/atfe
tar -xJf /tmp/atfe.tar.xz -C /opt/atfe --strip-components=1
rm /tmp/arm-gnu.tar.xz /tmp/atfe.tar.xz
# Docs and samples are not needed in the image.
rm -rf /opt/arm-gnu/share/doc /opt/atfe/samples
EOF2
ENV ARM_GNU_HOME=/opt/arm-gnu \
    ATFE_HOME=/opt/atfe \
    PATH=/opt/arm-gnu/bin:$PATH \
    CCACHE_DIR=/cache/ccache

# MISRA C++:2023 checkers: envy-ast on every build, CodeQL Coding Standards at
# the end of each feature. The CodeQL CLI version is the one the coding
# standards release supports.
ARG ENVY_AST_URL ENVY_AST_SHA256 CODEQL_URL CODEQL_SHA256 CODEQL_CS_URL CODEQL_CS_SHA256
RUN <<EOF2
set -eux
fetch "$ENVY_AST_URL" "$ENVY_AST_SHA256" /tmp/envy-ast.tar.gz
mkdir -p /opt/envy-ast
tar -xzf /tmp/envy-ast.tar.gz -C /opt/envy-ast --strip-components=1
fetch "$CODEQL_URL" "$CODEQL_SHA256" /tmp/codeql.tar.zst
tar --zstd -xf /tmp/codeql.tar.zst -C /opt
fetch "$CODEQL_CS_URL" "$CODEQL_CS_SHA256" /tmp/codeql-cs.zip
mkdir -p /opt/codeql-coding-standards
unzip -q /tmp/codeql-cs.zip -d /tmp/codeql-cs
# Each pack is a self-contained CodeQL pack bundle; unpack them side by side.
for pack in /tmp/codeql-cs/*.tgz; do
    name=$(basename "$pack" .tgz)
    mkdir -p "/opt/codeql-coding-standards/$name"
    tar -xzf "$pack" -C "/opt/codeql-coding-standards/$name"
done
rm -rf /tmp/codeql-cs
rm /tmp/envy-ast.tar.gz /tmp/codeql.tar.zst /tmp/codeql-cs.zip
EOF2
ENV ENVY_AST_HOME=/opt/envy-ast \
    CODEQL_HOME=/opt/codeql \
    CODEQL_CODING_STANDARDS=/opt/codeql-coding-standards \
    PATH=/opt/envy-ast:/opt/codeql:$PATH

# Android command-line build: JDK 25 LTS (shared with Ghidra in dev), the SDK
# packages fetched directly at pinned versions, and a pinned Gradle to
# bootstrap project wrappers. There is no sdkmanager: cmdline-tools 23+
# download an unpinned Android CLI at run time and send usage metrics.
# Each package is unpacked to the directory sdkmanager would use.
ARG ANDROID_PLATFORM_TOOLS_URL ANDROID_PLATFORM_TOOLS_SHA256 \
    ANDROID_PLATFORM ANDROID_PLATFORM_URL ANDROID_PLATFORM_SHA256 \
    ANDROID_BUILD_TOOLS ANDROID_BUILD_TOOLS_URL ANDROID_BUILD_TOOLS_SHA256 \
    ANDROID_NDK ANDROID_NDK_URL ANDROID_NDK_SHA256 \
    GRADLE_URL GRADLE_SHA256
ENV JAVA_HOME=/usr/lib/jvm/java-25-openjdk-amd64 \
    ANDROID_HOME=/opt/android-sdk \
    ANDROID_NDK_HOME=/opt/android-sdk/ndk/${ANDROID_NDK} \
    GRADLE_USER_HOME=/cache/gradle \
    PATH=/opt/gradle/bin:/opt/android-sdk/platform-tools:$PATH
COPY --chmod=0755 scripts/sdk-package-xml /usr/local/bin/sdk-package-xml
RUN --mount=type=cache,target=/var/cache/apt,sharing=locked \
    --mount=type=cache,target=/var/lib/apt/lists,sharing=locked <<EOF2
set -eux
apt-get update
apt-get install -y --no-install-recommends openjdk-25-jdk-headless
# install_pkg <url> <sha256> <sdkmanager path> <display name>
install_pkg() {
    local dir="$ANDROID_HOME/${3//;//}"
    fetch "$1" "$2" /tmp/pkg.zip
    rm -rf /tmp/pkg && mkdir /tmp/pkg
    unzip -q /tmp/pkg.zip -d /tmp/pkg
    mkdir -p "$(dirname "$dir")"
    mv /tmp/pkg/* "$dir"
    rm -rf /tmp/pkg /tmp/pkg.zip
    sdk-package-xml "$ANDROID_HOME" "$3" "$4"
}
install_pkg "$ANDROID_PLATFORM_TOOLS_URL" "$ANDROID_PLATFORM_TOOLS_SHA256" platform-tools "Android SDK Platform-Tools"
install_pkg "$ANDROID_PLATFORM_URL" "$ANDROID_PLATFORM_SHA256" "platforms;$ANDROID_PLATFORM" "Android SDK Platform ${ANDROID_PLATFORM#android-}"
install_pkg "$ANDROID_BUILD_TOOLS_URL" "$ANDROID_BUILD_TOOLS_SHA256" "build-tools;$ANDROID_BUILD_TOOLS" "Android SDK Build-Tools $ANDROID_BUILD_TOOLS"
install_pkg "$ANDROID_NDK_URL" "$ANDROID_NDK_SHA256" "ndk;$ANDROID_NDK" "NDK (Side by side) $ANDROID_NDK"
fetch "$GRADLE_URL" "$GRADLE_SHA256" /tmp/gradle.zip
unzip -q /tmp/gradle.zip -d /opt
mv /opt/gradle-* /opt/gradle
rm /tmp/gradle.zip
EOF2

############################################################################
# openocd-build: OpenOCD from a pinned commit, linked to the libusb flavour of
# hidapi so CMSIS-DAP v1 (HID) works through /dev/bus/usb without /dev/hidraw.
############################################################################
FROM base AS openocd-build
ARG OPENOCD_REPO OPENOCD_COMMIT
RUN --mount=type=cache,target=/var/cache/apt,sharing=locked \
    --mount=type=cache,target=/var/lib/apt/lists,sharing=locked <<EOF2
set -eux
apt-get update
apt-get install -y --no-install-recommends \
    build-essential autoconf automake libtool pkg-config texinfo \
    libusb-1.0-0-dev libhidapi-dev libjim-dev libftdi1-dev libcapstone-dev
EOF2
RUN <<EOF2
set -eux
git init -q /src/openocd
cd /src/openocd
git fetch -q --depth 1 "$OPENOCD_REPO" "$OPENOCD_COMMIT"
git checkout -q FETCH_HEAD
test "$(git rev-parse HEAD)" = "$OPENOCD_COMMIT"
git submodule update -q --init --depth 1
./bootstrap
# configure prefers hidapi-hidraw; presetting HIDAPI_* selects hidapi-libusb.
HIDAPI_CFLAGS="$(pkg-config --cflags hidapi-libusb)" HIDAPI_LIBS="$(pkg-config --libs hidapi-libusb)" \
    ./configure --prefix=/opt/openocd --enable-cmsis-dap --enable-cmsis-dap-v2 \
        --disable-werror --disable-doxygen-html
make -j"$(nproc)"
make install
EOF2

############################################################################
# dev: ci plus debug and flash tools, reverse-engineering GUIs, phone tools
# and Claude Code. Never replaces a ci tool with a different version.
############################################################################
FROM ci AS dev

RUN --mount=type=cache,target=/var/cache/apt,sharing=locked \
    --mount=type=cache,target=/var/lib/apt/lists,sharing=locked <<EOF2
set -eux
apt-get update
apt-get install -y --no-install-recommends \
    gdb-multiarch usbutils libusb-1.0-0 libhidapi-libusb0 libjim0.83 libftdi1-2 libcapstone5
EOF2

# OpenOCD: the backup debugger and GDB server.
COPY --from=openocd-build /opt/openocd /opt/openocd

# pyOCD: the main flasher; it loads the SDK's CMSIS flash algorithms (.FLM).
ARG PYOCD_VERSION
COPY requirements-pyocd.txt /tmp/requirements-pyocd.txt
RUN <<EOF2
set -eux
python3 -m venv /opt/pyocd
# --only-binary: building an sdist would fetch unhashed build dependencies.
/opt/pyocd/bin/pip install --no-cache-dir --require-hashes --only-binary=:all: -r /tmp/requirements-pyocd.txt
rm /tmp/requirements-pyocd.txt
test "$(/opt/pyocd/bin/pyocd --version)" = "$PYOCD_VERSION"
EOF2

# probe-rs and target-gen (imports .FLM flash algorithms into probe-rs targets).
ARG PROBE_RS_URL PROBE_RS_SHA256 TARGET_GEN_URL TARGET_GEN_SHA256
RUN <<EOF2
set -eux
fetch "$PROBE_RS_URL" "$PROBE_RS_SHA256" /tmp/probe-rs.tar.xz
fetch "$TARGET_GEN_URL" "$TARGET_GEN_SHA256" /tmp/target-gen.tar.xz
mkdir -p /opt/probe-rs/bin
tar -xJf /tmp/probe-rs.tar.xz -C /tmp
tar -xJf /tmp/target-gen.tar.xz -C /tmp
find /tmp -maxdepth 2 -type f \( -name probe-rs -o -name cargo-flash -o -name cargo-embed -o -name target-gen \) \
    -exec install -m 0755 {} /opt/probe-rs/bin/ \;
rm -rf /tmp/probe-rs* /tmp/target-gen*
EOF2

ENV PATH=/opt/openocd/bin:/opt/pyocd/bin:/opt/probe-rs/bin:$PATH

# Reverse engineering and phone tools, plus what GUIs need to show on the host
# desktop through X11/XWayland. openjdk-25-jdk adds the GUI libraries to the
# same JDK 25 the ci stage installed, for Ghidra (which requires 25).
# poppler-utils (pdftotext, pdfinfo, pdfimages) reads the vendor datasheets.
RUN --mount=type=cache,target=/var/cache/apt,sharing=locked \
    --mount=type=cache,target=/var/lib/apt/lists,sharing=locked <<EOF2
set -eux
apt-get update
apt-get install -y --no-install-recommends \
    openjdk-25-jdk \
    sigrok-cli pulseview sigrok-firmware-fx2lafw \
    wireshark tshark \
    poppler-utils \
    xvfb xauth x11-utils libxtst6 libxi6 libxrender1 libgl1 libegl1 \
    fonts-dejavu-core fontconfig
EOF2

# Ghidra. The wrapper runs it in the foreground so `./dev gui ghidra` keeps
# the container alive while the window is open. When Ghidra exits, it exports
# the projects in docs/re/ghidra/ to text (tools/ghidra-project), which is what
# git keeps; the project databases themselves are gitignored.
ARG GHIDRA_URL GHIDRA_SHA256
RUN <<EOF2
set -eux
fetch "$GHIDRA_URL" "$GHIDRA_SHA256" /tmp/ghidra.zip
unzip -q /tmp/ghidra.zip -d /opt
mv /opt/ghidra_* /opt/ghidra
rm /tmp/ghidra.zip
cat > /usr/local/bin/ghidra <<'WRAP'
#!/bin/sh
/opt/ghidra/support/launch.sh fg jdk Ghidra "${GHIDRA_MAXMEM:-}" "" ghidra.GhidraRun "$@"
status=$?
tool="${FOSSRING_ROOT:-}/tools/ghidra-project"
if [ -n "${FOSSRING_ROOT:-}" ] && [ -x "$tool" ]; then
    "$tool" export --quiet || echo "ghidra: the export failed; run tools/ghidra-project export" >&2
fi
exit $status
WRAP
chmod 0755 /usr/local/bin/ghidra
ln -s /opt/ghidra/support/analyzeHeadless /usr/local/bin/analyzeHeadless
EOF2

# GhidraMCP: a Ghidra plugin that serves the open program over a Unix socket,
# and the Python MCP bridge Claude Code starts from .mcp.json. The plugin is
# installed for every user; it's enabled once per settings volume (see
# Development.md). ghidra-mcp-headless serves a program without the GUI.
ARG GHIDRA_VERSION GHIDRA_MCP_VERSION GHIDRA_MCP_URL GHIDRA_MCP_SHA256
COPY requirements-ghidra-mcp.txt /tmp/requirements-ghidra-mcp.txt
RUN <<EOF2
set -eux
fetch "$GHIDRA_MCP_URL" "$GHIDRA_MCP_SHA256" /tmp/ghidra-mcp.zip
unzip -q /tmp/ghidra-mcp.zip -d /opt/ghidra/Ghidra/Extensions
rm /tmp/ghidra-mcp.zip
# A plugin built for another Ghidra version is refused at start-up.
grep -qx "version=$GHIDRA_VERSION" /opt/ghidra/Ghidra/Extensions/GhidraMCP/extension.properties
test -f "/opt/ghidra/Ghidra/Extensions/GhidraMCP/lib/GhidraMCP-$GHIDRA_MCP_VERSION.jar"
python3 -m venv /opt/ghidra-mcp
# --only-binary: building an sdist would fetch unhashed build dependencies.
/opt/ghidra-mcp/bin/pip install --no-cache-dir --require-hashes --only-binary=:all: -r /tmp/requirements-ghidra-mcp.txt
rm /tmp/requirements-ghidra-mcp.txt
test "$(/opt/ghidra-mcp/bin/python -c 'import importlib.metadata as m; print(m.version("ghidra-mcp-bridge"))')" = "$GHIDRA_MCP_VERSION"
ln -s /opt/ghidra-mcp/bin/bridge-mcp-ghidra /usr/local/bin/bridge-mcp-ghidra
cat > /usr/local/bin/ghidra-mcp-headless <<'WRAP'
#!/bin/sh
# Serves a program to the GhidraMCP bridge without the Ghidra GUI.
# Options: ghidra-mcp-headless --help
cp=$(find /opt/ghidra/Ghidra/Extensions/GhidraMCP/lib /opt/ghidra/Ghidra/Framework \
          /opt/ghidra/Ghidra/Features /opt/ghidra/Ghidra/Processors -path '*/lib/*.jar' | tr '\n' :)
exec java -cp "$cp" com.xebyte.headless.GhidraMCPHeadlessServer "$@"
WRAP
chmod 0755 /usr/local/bin/ghidra-mcp-headless
EOF2
# The bridge finds Ghidra's socket under a per-user directory named from
# $USER, which Docker leaves unset; Java names it from the account (root).
ENV USER=root

# scrcpy (phone mirroring). The wrapper adds --no-audio by default; the
# release's bundled adb is removed so the SDK's pinned adb is the only one.
ARG SCRCPY_URL SCRCPY_SHA256
RUN <<EOF2
set -eux
fetch "$SCRCPY_URL" "$SCRCPY_SHA256" /tmp/scrcpy.tar.gz
mkdir -p /opt/scrcpy
tar -xzf /tmp/scrcpy.tar.gz -C /opt/scrcpy --strip-components=1
rm -f /tmp/scrcpy.tar.gz /opt/scrcpy/adb
cat > /usr/local/bin/scrcpy <<'WRAP'
#!/bin/sh
export ADB=/opt/android-sdk/platform-tools/adb
exec /opt/scrcpy/scrcpy --no-audio "$@"
WRAP
chmod 0755 /usr/local/bin/scrcpy
EOF2

# Claude Code, pinned native binary. Its auto-updater is off: updates come
# through pins.env like every other tool.
ARG CLAUDE_CODE_URL CLAUDE_CODE_SHA256
RUN fetch "$CLAUDE_CODE_URL" "$CLAUDE_CODE_SHA256" /usr/local/bin/claude && chmod 0755 /usr/local/bin/claude
ENV DISABLE_AUTOUPDATER=1

# The credential guard (Development.md, "Git and credentials"): VS Code runs it
# on attach, and every interactive shell runs it quietly, so a terminal that
# VS Code gave git askpass hooks shows the banner at once.
COPY --chmod=0755 scripts/check-no-credentials /usr/local/bin/check-no-credentials
RUN printf '\n# FOSSRing: warn if credentials are reachable\n[ -x /usr/local/bin/check-no-credentials ] && /usr/local/bin/check-no-credentials --terminal\n' >> /etc/bash.bashrc
