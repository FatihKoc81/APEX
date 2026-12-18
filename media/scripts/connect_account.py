"""Hesap bağlama, telefondan ve Termux'suz (GitHub Actions: .github/workflows/hesap-bagla.yml).

  tiktok     Dönüş adresindeki code= ile TikTok yenileme anahtarını alır, TIKTOK_REFRESH_TOKEN secret'ına yazar.
  instagram  IG_ACCESS_TOKEN'ı yeniler (60 günlük süre baştan başlar) ve secret'a geri yazar.

Anahtarlar hiçbir yere yazdırılmaz (depo herkese açık): yalnızca `gh secret set` ile şifreli kaydedilir.
Secret yazmak için APEX_SECRETS_PAT gerekir (yalnızca APEX, "Secrets: Read and write" izinli ince ayarlı token).
"""
import os
import subprocess
import sys
import urllib.parse

import requests

TIKTOK_TOKEN = "https://open.tiktokapis.com/v2/oauth/token/"
IG_REFRESH = "https://graph.instagram.com/refresh_access_token"
REDIRECT = "https://github.com/FatihKoc81/APEX"


class ConnectError(Exception):
    pass


def code_from(url: str) -> str:
    """Tarayıcının adres çubuğundaki dönüş adresinden code= değerini alır (yalnız code da olabilir)."""
    url = (url or "").strip()
    if not url:
        raise ConnectError("Dönüş adresi boş")
    if "://" not in url and "=" not in url:
        return url
    q = urllib.parse.parse_qs(urllib.parse.urlparse(url).query)
    if "code" not in q:
        raise ConnectError("Adreste code= yok" + (": " + q["error"][0] if "error" in q else ""))
    return q["code"][0]


def tiktok_refresh_token(code: str, env=os.environ, http=requests) -> str:
    r = http.post(TIKTOK_TOKEN, headers={"Content-Type": "application/x-www-form-urlencoded"}, data={
        "client_key": env["TIKTOK_CLIENT_KEY"].strip(), "client_secret": env["TIKTOK_CLIENT_SECRET"].strip(),
        "code": code, "grant_type": "authorization_code",
        "redirect_uri": (env.get("TIKTOK_REDIRECT_URI") or REDIRECT).strip()}, timeout=30).json()
    tok = r.get("refresh_token")
    if not tok:
        raise ConnectError("TikTok anahtar vermedi: " + str(r.get("error_description") or r.get("error") or "?")[:200])
    return tok


def instagram_refresh(env=os.environ, http=requests) -> str:
    r = http.get(IG_REFRESH, params={"grant_type": "ig_refresh_token",
                                     "access_token": env["IG_ACCESS_TOKEN"].strip()}, timeout=30).json()
    tok = r.get("access_token")
    if not tok:
        raise ConnectError("Instagram anahtarı yenilenmedi: " + str((r.get("error") or {}).get("message") or "?")[:200])
    return tok


def save_secret(name: str, value: str, run=subprocess.run) -> None:
    print("::add-mask::" + value)
    p = run(["gh", "secret", "set", name, "--repo", os.environ.get("GITHUB_REPOSITORY", "FatihKoc81/APEX")],
            input=value, text=True, capture_output=True)
    if p.returncode != 0:
        raise ConnectError(f"{name} kaydedilemedi (APEX_SECRETS_PAT izni?)")


def main(argv=sys.argv[1:], env=os.environ) -> None:
    what = (argv[0] if argv else "").strip().lower()
    if what == "tiktok":
        save_secret("TIKTOK_REFRESH_TOKEN", tiktok_refresh_token(code_from(env.get("DONUS_ADRESI", "")), env))
        print("TikTok bağlandı: TIKTOK_REFRESH_TOKEN kaydedildi.")
    elif what == "instagram":
        save_secret("IG_ACCESS_TOKEN", instagram_refresh(env))
        print("Instagram anahtarı yenilendi: IG_ACCESS_TOKEN kaydedildi.")
    else:
        raise ConnectError("tiktok ya da instagram")


if __name__ == "__main__":
    try:
        main()
    except (ConnectError, KeyError) as e:
        print("::error::" + (f"Eksik secret: {e}" if isinstance(e, KeyError) else str(e)))
        sys.exit(1)
