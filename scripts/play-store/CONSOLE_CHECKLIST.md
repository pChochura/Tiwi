# Play Console checklist for Tiwi (items the API cannot set)

Package: `com.pointlessapps.filman`. Listing text, images, contact details and release notes are
pushed by `./scripts/publish_listing.sh` (dry run by default, `--commit` to publish).
Everything below has to be done by hand in Play Console.

## Before the first production release

- [ ] **Production build has no author stream API.** Release a build whose `STREAM_API_BASE_URL`
      and `STREAM_API_KEY` are empty. Do not promote 2.94 (internal) to production.
- [ ] **Store name** shows "Tiwi" (Grow > Store presence > Main store listing). Pushed by script.
- [ ] **Contact email** (required) and website. Pass `--contact-email` / `--contact-website`
      to `publish_listing.sh`, or set them in the Console.
- [ ] **Privacy policy URL** (Policy and programs > App content). Required. It must cover: no
      account data beyond optional self-hosted sync, TMDB requests, subtitle providers
      (OpenSubtitles, Wyzie), optional Edge/neural TTS requests, crash reports (GlitchTip).
- [ ] **Data safety form.** Declare what the app collects/shares, matching the privacy policy:
      crash logs and diagnostics (GlitchTip), app activity (watch history, only when the user
      runs the sync server), and that data is encrypted in transit.
- [ ] **Content rating questionnaire (IARC).** Answer for a media catalog/player with
      user-configured sources and no user-to-user communication.
- [ ] **Target audience: 13+ (or 18+). Do NOT select "under 13" / "Designed for children".**
      The Kids section is only a catalog filter; selecting children triggers the Families policy.
- [ ] **Ads:** "No, my app does not contain ads".
- [ ] **App access** (Policy and programs > App content > App access). Select "All functionality
      is available without special access", or provide instructions. Suggested text:
      "Tiwi is a catalog and player client. The catalog works without any setup.
      Video playback needs a user-provided stream API (Settings), which the app does not ship
      with. Reviewers can verify catalog browsing, search, details, subtitle settings and
      voice-over settings without it."
- [ ] **Government apps / Financial features / Health:** "No".
- [ ] **News app / COVID-19 apps:** "No".

## Android TV

- [ ] **Form factors > Android TV:** opt in and confirm the TV checklist:
      Leanback launcher activity and `android:banner` (present in the manifest),
      D-pad navigation for every screen, touchscreen not required.
- [ ] TV banner (1280x720) and TV screenshots (pushed by script) are present.
- [ ] TV quality check: no Play Store "Not available for TV" warnings after upload.

## Store listing

- [ ] Default language is en-US. pl-PL is added as a second language (pushed by script).
- [ ] Review the uploaded screenshots in the Console. The listing images come from
      `docs/images` and show real movie posters and an "IMDB" badge. If Play review complains
      about third-party trademarks or posters, re-shoot with public-domain titles
      (e.g. Blender Foundation films) and remove the IMDb badge from the app UI.
- [ ] Player screenshots are intentionally excluded: the existing captures show a camera-rip
      with a watermark. Re-shoot with a legitimate title before adding them.
- [ ] Tablet (7"/10") screenshots are optional and not pushed. Add them for better tablet ranking.

## Release

- [ ] Follow `AGENTS.md`: tests, version bump, commit/push, then `./scripts/publish_internal.sh`.
- [ ] Release notes: by default each `listing/<lang>/release_notes.txt` is used. `-n` or `-f`
      overrides it with a single language, so omit them to publish both languages.
- [ ] Production rollout: staged (for example 10%), watch the pre-launch report and crash rate.

## TMDB requirements

- [ ] About screen shows the TMDB logo and: "This product uses the TMDB API but is not endorsed
      or certified by TMDB." (also present in the store full description).
- [ ] TMDB API key is registered to this app, and the usage type matches (non-commercial).
