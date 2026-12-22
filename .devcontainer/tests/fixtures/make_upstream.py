#!/usr/bin/env python3
"""make_upstream.py <pins.env> <out.json>: write an update-pins fixture that
stands in for every upstream server, so update-pins.bats runs offline.

Upstream mirrors the given pins, except:
- scrcpy has one newer release (its last version number + 1, made-up SHA-256),
  so exactly one tool is out of date;
- Claude Code's stable channel is older than the pin, which must not count;
- decoys the resolvers must skip: an ATfL release and an ATfE prerelease
  with a normal tag in arm/arm-toolchain, a canary-channel and an android-canary-*
  Android platform.
Built from pins.env at test time, so it never goes stale when pins change."""
import json
import re
import sys

pins = dict(re.findall(r"^([A-Z0-9_]+)=(.*)$", open(sys.argv[1]).read(), re.M))
A = "https://dl.google.com/android/repository/"
CC = "https://downloads.claude.ai/claude-code-releases/"


def gh(tag, assets, pre=False):
    return {"tag_name": tag, "draft": False, "prerelease": pre,
            "assets": [{"name": u.rsplit("/", 1)[1], "browser_download_url": u,
                        "digest": "sha256:" + s} for u, s in assets]}


def pin(prefix):
    return pins[prefix + "_URL"], pins[prefix + "_SHA256"]


def pkg(path, rev, url, sha1, channel="channel-0"):
    major, minor, micro = (rev.split(".") + ["0", "0"])[:3]
    return (f'<remotePackage path="{path}"><revision><major>{major}</major><minor>{minor}</minor>'
            f'<micro>{micro}</micro></revision><channelRef ref="{channel}"/><archives><archive>'
            f'<complete><size>1</size><checksum type="sha1">{sha1}</checksum>'
            f'<url>{url.removeprefix(A)}</url></complete><host-os>linux</host-os></archive>'
            f'</archives></remotePackage>')


def older(version):
    parts = version.split(".")
    parts[-1] = str(int(parts[-1]) - 1)
    return ".".join(parts)


sc = pins["SCRCPY_VERSION"].split(".")
sc[-1] = str(int(sc[-1]) + 1)
sc_new = ".".join(sc)
sc_url = f"https://github.com/Genymobile/scrcpy/releases/download/v{sc_new}/scrcpy-linux-x86_64-v{sc_new}.tar.gz"
cs_tag = "v" + pins["CODEQL_CS_VERSION"]
cli = pins["CODEQL_VERSION"]
arm = pins["ARM_GNU_URL"]
cc_old = older(pins["CLAUDE_CODE_VERSION"])
ndk, bt, plat = pins["ANDROID_NDK"], pins["ANDROID_BUILD_TOOLS"], pins["ANDROID_PLATFORM"]

xml = ('<sdk:sdk-repository xmlns:sdk="x"><channel id="channel-0">stable</channel>'
       '<channel id="channel-3">canary</channel>'
       + pkg("platform-tools", pins["ANDROID_PLATFORM_TOOLS_VERSION"], pins["ANDROID_PLATFORM_TOOLS_URL"], "1" * 40)
       + pkg(f"platforms;{plat}", "1", pins["ANDROID_PLATFORM_URL"], "2" * 40)
       + pkg("platforms;android-canary-2", "1", A + "platform-canary.zip", "9" * 40)
       + pkg("platforms;android-999.0", "1", A + "platform-999.0_r01.zip", "8" * 40, "channel-3")
       + pkg(f"build-tools;{bt}", bt, pins["ANDROID_BUILD_TOOLS_URL"], "3" * 40)
       + pkg(f"ndk;{ndk}", ndk, pins["ANDROID_NDK_URL"], "4" * 40)
       + "</sdk:sdk-repository>")

fixture = {
    "now": "2026-12-21T12:00:00+00:00",
    "responses": {
        "https://auth.docker.io/token?service=registry.docker.io&scope=repository:library/ubuntu:pull":
            {"token": "t"},
        arm + ".sha256asc": f"{pins['ARM_GNU_SHA256']}  {arm.rsplit('/', 1)[1]}\n",
        "https://api.github.com/repos/arm/arm-toolchain/releases?per_page=100": [
            gh("release-999.0.0-ATfL", [("https://example.invalid/ATfL.tar.xz", "0" * 64)]),
            gh("release-999.0.0-ATfE", [("https://example.invalid/ATfE-999.0.0-Linux-x86_64.tar.xz", "0" * 64)], pre=True),
            gh(f"release-{pins['ATFE_VERSION']}-ATfE", [pin("ATFE")])],
        "https://api.github.com/repos/ragjarik/envy-ast/releases?per_page=100":
            [gh("v" + pins["ENVY_AST_VERSION"], [pin("ENVY_AST")])],
        "https://api.github.com/repos/github/codeql-coding-standards/releases?per_page=100":
            [gh(cs_tag, [pin("CODEQL_CS")])],
        f"https://raw.githubusercontent.com/github/codeql-coding-standards/{cs_tag}/supported_codeql_configs.json":
            {"supported_environment": [{"codeql_cli": cli}]},
        f"https://api.github.com/repos/github/codeql-action/releases/tags/codeql-bundle-v{cli}":
            gh("codeql-bundle-v" + cli, [pin("CODEQL")]),
        A + "repository2-3.xml": xml,
        "https://services.gradle.org/versions/current":
            {"version": pins["GRADLE_VERSION"], "downloadUrl": pins["GRADLE_URL"],
             "checksumUrl": pins["GRADLE_URL"] + ".sha256"},
        pins["GRADLE_URL"] + ".sha256": pins["GRADLE_SHA256"],
        "https://api.github.com/repos/openocd-org/openocd/commits/master": {"sha": pins["OPENOCD_COMMIT"]},
        "https://api.github.com/repos/probe-rs/probe-rs/releases?per_page=100":
            [gh("v" + pins["PROBE_RS_VERSION"],
                [pin("PROBE_RS"), (pins["TARGET_GEN_URL"], pins["TARGET_GEN_SHA256"])])],
        "https://pypi.org/pypi/pyocd/json": {"info": {"version": pins["PYOCD_VERSION"]}},
        "https://api.github.com/repos/NationalSecurityAgency/ghidra/releases?per_page=100":
            [gh(f"Ghidra_{pins['GHIDRA_VERSION']}_build", [pin("GHIDRA")])],
        "https://api.github.com/repos/bethington/ghidra-mcp/releases?per_page=100":
            [gh("v" + pins["GHIDRA_MCP_VERSION"], [pin("GHIDRA_MCP")])],
        "https://api.github.com/repos/Genymobile/scrcpy/releases?per_page=100":
            [gh("v" + sc_new, [(sc_url, "5" * 64)]), gh("v" + pins["SCRCPY_VERSION"], [pin("SCRCPY")])],
        CC + "stable": cc_old + "\n",
        f"{CC}{cc_old}/manifest.json": {"platforms": {"linux-x64": {"checksum": "6" * 64}}},
    },
    "headers": {"https://registry-1.docker.io/v2/library/ubuntu/manifests/26.04":
                {"Docker-Content-Digest": pins["UBUNTU_DIGEST"]}},
    "hashes": {
        pins["ANDROID_PLATFORM_TOOLS_URL"]: {"sha1": "1" * 40, "sha256": pins["ANDROID_PLATFORM_TOOLS_SHA256"]},
        pins["ANDROID_PLATFORM_URL"]: {"sha1": "2" * 40, "sha256": pins["ANDROID_PLATFORM_SHA256"]},
        pins["ANDROID_BUILD_TOOLS_URL"]: {"sha1": "3" * 40, "sha256": pins["ANDROID_BUILD_TOOLS_SHA256"]},
        pins["ANDROID_NDK_URL"]: {"sha1": "4" * 40, "sha256": pins["ANDROID_NDK_SHA256"]},
    },
}
with open(sys.argv[2], "w") as f:
    json.dump(fixture, f, indent=1)
