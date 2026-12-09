#!/usr/bin/env python3
"""Pushes the Tiwi store listing (texts + images) to Google Play in a single edit.

SAFE BY DEFAULT: without --commit the edit is validated and then deleted, so nothing
changes in Play Console.

Usage:
  python push_listing.py                 # dry run, all languages
  python push_listing.py --lang pl-PL    # dry run, one language
  python push_listing.py --commit        # really publish the listing
"""
import argparse
import os
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

import listing_text  # noqa: E402
import prepare_assets  # noqa: E402

DEFAULT_LANGUAGE = "en-US"
IMAGES_DIR = HERE / "listing" / "images"
SINGLE_IMAGE_TYPES = ["icon", "featureGraphic", "tvBanner"]
MULTI_IMAGE_TYPES = ["phoneScreenshots", "tvScreenshots"]
MIME = {".png": "image/png", ".jpg": "image/jpeg", ".jpeg": "image/jpeg"}


def collect_images(images_dir: Path) -> dict[str, list[Path]]:
    """Returns {imageType: [files in upload order]} for files that exist."""
    result: dict[str, list[Path]] = {}
    for t in SINGLE_IMAGE_TYPES:
        for ext in (".png", ".jpg"):
            f = images_dir / f"{t}{ext}"
            if f.is_file():
                result[t] = [f]
                break
    for t in MULTI_IMAGE_TYPES:
        d = images_dir / t
        files = sorted(p for p in d.glob("*") if p.suffix.lower() in MIME) if d.is_dir() else []
        if files:
            result[t] = files
    return result


def push_listings(service, package: str, edit_id: str, langs: list[str], base: Path) -> None:
    for lang in langs:
        t = listing_text.load_language(lang, base)
        body = {
            "language": lang,
            "title": t["title"],
            "shortDescription": t["short"],
            "fullDescription": t["full"],
        }
        service.edits().listings().update(
            packageName=package, editId=edit_id, language=lang, body=body
        ).execute()
        print(f"   ✓ listing text updated ({lang})")


def push_images(service, package: str, edit_id: str, language: str, images: dict[str, list[Path]], media_cls) -> None:
    for image_type, files in images.items():
        service.edits().images().deleteall(
            packageName=package, editId=edit_id, language=language, imageType=image_type
        ).execute()
        for f in files:
            media = media_cls(str(f), mimetype=MIME[f.suffix.lower()])
            service.edits().images().upload(
                packageName=package,
                editId=edit_id,
                language=language,
                imageType=image_type,
                media_body=media,
            ).execute()
        print(f"   ✓ {image_type}: {len(files)} image(s) uploaded ({language})")


def push_details(service, package: str, edit_id: str, args) -> None:
    body = {"defaultLanguage": DEFAULT_LANGUAGE}
    if args.contact_email:
        body["contactEmail"] = args.contact_email
    if args.contact_website:
        body["contactWebsite"] = args.contact_website
    if args.contact_phone:
        body["contactPhone"] = args.contact_phone
    service.edits().details().patch(packageName=package, editId=edit_id, body=body).execute()
    print(f"   ✓ app details updated ({', '.join(sorted(body))})")


def run(service, package: str, args, media_cls, listing_base: Path = listing_text.LISTING_DIR,
        images_dir: Path = IMAGES_DIR) -> None:
    langs = args.lang or listing_text.available_languages(listing_base)
    edit_id = service.edits().insert(packageName=package, body={}).execute()["id"]
    print(f"   Edit created: {edit_id}")
    committed = False
    try:
        push_details(service, package, edit_id, args)
        push_listings(service, package, edit_id, langs, listing_base)
        if not args.skip_images:
            images = collect_images(images_dir)
            push_images(service, package, edit_id, DEFAULT_LANGUAGE, images, media_cls)
        service.edits().validate(packageName=package, editId=edit_id).execute()
        print("   ✓ Edit validated by Google Play")
        if args.commit:
            service.edits().commit(packageName=package, editId=edit_id).execute()
            committed = True
            print("   ✓ Edit COMMITTED. Listing is live.")
    finally:
        if not committed:
            try:
                service.edits().delete(packageName=package, editId=edit_id).execute()
                print("   ✓ Dry run: edit deleted, nothing was changed.")
            except Exception as e:  # noqa: BLE001
                print(f"   ⚠️ Could not delete edit {edit_id}: {e}", file=sys.stderr)


def parse_args(argv=None):
    p = argparse.ArgumentParser(description="Push the Play Store listing (dry run unless --commit).")
    p.add_argument("--credentials", "-c", help="Service account JSON key path.")
    p.add_argument("--package-name", "-p", help="Application id (default: read from app/build.gradle.kts).")
    p.add_argument("--lang", action="append", help="Language to push (repeatable). Default: all folders.")
    p.add_argument("--commit", action="store_true", help="Commit the edit (publish). Default is a dry run.")
    p.add_argument("--dry-run", action="store_true", help="Explicit dry run (this is the default).")
    p.add_argument("--skip-images", action="store_true", help="Only push texts and details.")
    p.add_argument("--contact-email")
    p.add_argument("--contact-website")
    p.add_argument("--contact-phone")
    args = p.parse_args(argv)
    if args.commit and args.dry_run:
        p.error("--commit and --dry-run are mutually exclusive")
    return args


def main(argv=None) -> int:
    args = parse_args(argv)

    errs = listing_text.validate_all()
    if not args.skip_images:
        errs += prepare_assets.check_all()
    if errs:
        print("❌ Local validation failed:\n" + "\n".join(f"  - {e}" for e in errs), file=sys.stderr)
        return 1

    from google.oauth2 import service_account
    from googleapiclient.discovery import build
    from googleapiclient.errors import HttpError
    from googleapiclient.http import MediaFileUpload
    import publish_to_play_store as pub

    root = pub.find_project_root()
    package = args.package_name or os.environ.get("PACKAGE_NAME") or pub.extract_package_name_from_gradle(root)
    if not package:
        print("❌ Package name could not be determined.", file=sys.stderr)
        return 1
    cred = Path(args.credentials) if args.credentials else pub.find_default_credentials(root)
    if not cred or not Path(cred).is_file():
        print("❌ Service account key not found (use --credentials).", file=sys.stderr)
        return 1

    mode = "COMMIT (live)" if args.commit else "DRY RUN"
    print(f"📦 {package}  |  mode: {mode}")
    creds = service_account.Credentials.from_service_account_file(str(cred), scopes=pub.PLAY_CONSOLE_SCOPES)
    service = build("androidpublisher", "v3", credentials=creds, cache_discovery=False)
    try:
        run(service, package, args, MediaFileUpload)
    except HttpError as e:
        print(f"❌ Google Play API error: {e}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
