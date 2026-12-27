#!/usr/bin/env bash
# Run only in a trusted signing job, after signing and before upload.
set -euo pipefail
file=$(realpath -- "$1")
pin=${SIGNER_SHA256:?}
[[ -s "$file" && "$pin" =~ ^[a-f0-9]{64}$ && "$GITHUB_RUN_ATTEMPT" =~ ^[1-9][0-9]*$ ]]
kind=${file##*.}
case "$kind" in
  apk)
    report=$("${APKSIGNER:-apksigner}" verify --print-certs "$file")
    actual=$(sed -nE 's/^Signer #[0-9]+ certificate SHA-256 digest: ([a-f0-9]+)$/\1/p' <<<"$report")
    [[ "$actual" == "$pin" ]] ;;
  aab)
    tmp=$(mktemp -d)
    trap 'rm -rf "$tmp"' EXIT
    cat >"$tmp/Verify.java" <<'JAVA'
import java.util.*;
import java.util.jar.*;
import java.security.*;
import java.io.*;
class Verify {
  public static void main(String[] args) throws Exception {
    try (var jar = new JarFile(args[0], true)) {
      var names = new HashSet<String>();
      for (var entry : Collections.list(jar.entries())) {
        String n = entry.getName();
        if (!names.add(n)) throw new SecurityException("Duplicate entry");
        if (entry.isDirectory() || n.matches("(?i)META-INF/(MANIFEST[.]MF|[^/]+[.](SF|RSA|DSA|EC))")) continue;
        try(var in = jar.getInputStream(entry)) { in.transferTo(OutputStream.nullOutputStream()); }
        var signers = entry.getCodeSigners();
        if (signers == null || signers.length != 1) throw new SecurityException("Missing or extra signer");
        var leaf = signers[0].getSignerCertPath().getCertificates().get(0);
        var hash = MessageDigest.getInstance("SHA-256").digest(leaf.getEncoded());
        if (!HexFormat.of().formatHex(hash).equals(args[1])) throw new SecurityException("Unexpected signer");
      }
      if (!names.containsAll(List.of("BundleConfig.pb","base/manifest/AndroidManifest.xml"))) throw new SecurityException("Missing bundle structure");
    }
  }
}
JAVA
    java "$tmp/Verify.java" "$file" "$pin" ;;
  *) exit 2 ;;
esac
digest=$(sha256sum < "$file" | cut -d' ' -f1)
echo "artifact=apex-signed-$kind-$GITHUB_RUN_ATTEMPT-$digest-$pin" >> "${GITHUB_OUTPUT:?}"
