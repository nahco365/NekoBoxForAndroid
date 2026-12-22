#!/bin/bash
set -e

source ../buildScript/lib/core/get_source_env.sh

if [ -d .build ]; then
    chmod -R 777 .build
fi
rm -rf .build 2>/dev/null
set -e

if [ -z "$GOPATH" ]; then
    GOPATH=$(go env GOPATH)
fi

# Keep the pinned upstream checkout because go.mod replaces golang.org/x/mobile with it.
if [ ! -d gomobile ]; then
    git clone --no-checkout "$REPOSITORY_GOMOBILE" gomobile
fi
pushd gomobile
git remote set-url origin "$REPOSITORY_GOMOBILE"
git fetch origin "$COMMIT_GOMOBILE"
git checkout "$COMMIT_GOMOBILE"

# Build both tools from the same pinned source revision. Do not run gomobile
# init here: its @latest gobind install would break this version pairing.
go install ./cmd/gomobile ./cmd/gobind
popd
