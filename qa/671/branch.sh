#!/usr/bin/env bash
# Replaces the content of one result branch (first argument, always claude/apex-70[0-9]-*) with a folder.
set -euo pipefail
case "$1" in claude/apex-70[0-9]-*) ;; *) echo 'only own result branches'; exit 1;; esac
D=$(mktemp -d); cp -r "$2"/. "$D"; find "$D" -size +40M -delete; U=$(git config --get remote.origin.url); H=$(git config --get-regexp 'http\..*extraheader' | head -1 | cut -d' ' -f2- || true)
cd "$D"; git init -q -b out; git add -A; git -c user.name=apex-deneme -c user.email=apex-deneme@users.noreply.github.com commit -qm "Deneme sonucu ${GITHUB_SHA:-}"
git -c "http.https://github.com/.extraheader=$H" push -qf "$U" "out:refs/heads/$1"
