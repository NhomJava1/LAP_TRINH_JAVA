FROM ubuntu:24.04

# Keep Ubuntu's GPG-verified HTTP mirror for initial bootstrap because minimal
# ubuntu:24.04 does not include ca-certificates yet.
RUN export DEBIAN_FRONTEND=noninteractive \
    && apt-get update \
    && apt-get install -y --no-install-recommends ca-certificates curl bash git tar \
    && rm -rf /var/lib/apt/lists/*

ENV PATH="/root/.local/bin:${PATH}"

# Install a pinned suiup release directly. The upstream install script looks up
# the latest release through the GitHub API, which can return 403 in CI.
ARG SUIUP_VERSION=v0.1.1
ARG TARGETARCH
RUN set -eux; \
    case "${TARGETARCH:-$(dpkg --print-architecture)}" in \
        amd64|x86_64) SUIUP_ARCH=x86_64 ;; \
        arm64|aarch64) SUIUP_ARCH=arm64 ;; \
        *) echo "Unsupported architecture: ${TARGETARCH:-$(dpkg --print-architecture)}" >&2; exit 1 ;; \
    esac; \
    curl -fsSL "https://github.com/MystenLabs/suiup/releases/download/${SUIUP_VERSION}/suiup-Linux-musl-${SUIUP_ARCH}.tar.gz" -o /tmp/suiup.tar.gz; \
    tar -xzf /tmp/suiup.tar.gz -C /tmp; \
    mkdir -p /root/.local/bin; \
    install -m 0755 /tmp/suiup /root/.local/bin/suiup; \
    rm -f /tmp/suiup /tmp/suiup.tar.gz; \
    suiup install sui@testnet

WORKDIR /workspace

ENTRYPOINT ["sui"]
