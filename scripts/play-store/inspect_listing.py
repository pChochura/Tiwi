#!/usr/bin/env python3
"""Read-only dump of the Google Play listing state (edit is created, then deleted, never committed)."""
import json, sys
from pathlib import Path
from google.oauth2 import service_account
from googleapiclient.discovery import build

ROOT = Path(__file__).resolve().parent
KEY = ROOT / "service-account.json"
PKG = "com.pointlessapps.filman"
IMAGE_TYPES = ["icon", "featureGraphic", "tvBanner", "phoneScreenshots",
               "sevenInchScreenshots", "tenInchScreenshots", "tvScreenshots"]

creds = service_account.Credentials.from_service_account_file(
    str(KEY), scopes=["https://www.googleapis.com/auth/androidpublisher"])
svc = build("androidpublisher", "v3", credentials=creds, cache_discovery=False)

out = {}
edit_id = svc.edits().insert(packageName=PKG, body={}).execute()["id"]
try:
    out["details"] = svc.edits().details().get(packageName=PKG, editId=edit_id).execute()
    out["listings"] = {}
    for l in svc.edits().listings().list(packageName=PKG, editId=edit_id).execute().get("listings", []):
        lang = l["language"]
        l["fullDescriptionLength"] = len(l.get("fullDescription", ""))
        l["images"] = {}
        for t in IMAGE_TYPES:
            try:
                imgs = svc.edits().images().list(
                    packageName=PKG, editId=edit_id, language=lang, imageType=t
                ).execute().get("images", [])
                l["images"][t] = len(imgs)
            except Exception as e:
                l["images"][t] = f"error: {str(e)[:80]}"
        out["listings"][lang] = l
    out["tracks"] = svc.edits().tracks().list(packageName=PKG, editId=edit_id).execute().get("tracks", [])
finally:
    svc.edits().delete(packageName=PKG, editId=edit_id).execute()

dest = ROOT / "listing_dump.json"
dest.write_text(json.dumps(out, ensure_ascii=False, indent=2), encoding="utf-8")
print(json.dumps(out, ensure_ascii=False, indent=2))
print(f"\nSaved to {dest}", file=sys.stderr)