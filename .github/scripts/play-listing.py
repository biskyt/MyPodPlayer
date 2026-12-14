"""Sends the store listing in store/ to Google Play through the Play Developer API's edits: for each language folder in
store/listing/ (for example en-GB), its title and short and full descriptions, with the icon, the feature graphic and
the phone, 7-inch tablet and 10-inch tablet screenshots. Each kind of picture is replaced as a whole, in the order of
the files' names.

Usage: play-listing.py <package>  (with the service account's JSON key in PLAY_SERVICE_ACCOUNT_JSON)
"""
import json
import os
import sys
from pathlib import Path

from google.auth.transport.requests import AuthorizedSession
from google.oauth2 import service_account

PACKAGE = sys.argv[1]
STORE = Path("store")
API = f"https://androidpublisher.googleapis.com/androidpublisher/v3/applications/{PACKAGE}/edits"
UPLOAD = f"https://androidpublisher.googleapis.com/upload/androidpublisher/v3/applications/{PACKAGE}/edits"

# Play's limits on the text, in characters.
LIMITS = {"title": 30, "short-description": 80, "full-description": 4000}

# Each Play picture type and its files, in upload order.
IMAGES = {
    "icon": [STORE / "graphics/icon-512.png"],
    "featureGraphic": [STORE / "graphics/feature-graphic-1024x500.png"],
    "phoneScreenshots": sorted((STORE / "screenshots/phone").glob("*.png")),
    "sevenInchScreenshots": sorted((STORE / "screenshots/tablet-7").glob("*.png")),
    "tenInchScreenshots": sorted((STORE / "screenshots/tablet-10").glob("*.png")),
}


def text(language, name):
    value = (STORE / "listing" / language / f"{name}.txt").read_text(encoding="utf-8").strip()
    if len(value) > LIMITS[name]:
        sys.exit(f"{language} {name} has {len(value)} characters: Play takes at most {LIMITS[name]}")
    return value


def check(response, what):
    if not response.ok:
        # Play's error says why (no access, no such app). It holds no secret.
        sys.exit(f"{what} failed: HTTP {response.status_code}\n{response.text}")
    return response.json() if response.content else {}


LANGUAGES = sorted(d.name for d in (STORE / "listing").iterdir() if d.is_dir())
if not LANGUAGES:
    sys.exit("No language folders in store/listing/")
listings = {
    language: {
        "language": language,
        "title": text(language, "title"),
        "shortDescription": text(language, "short-description"),
        "fullDescription": text(language, "full-description"),
    }
    for language in LANGUAGES
}
for kind, files in IMAGES.items():
    if not files or not all(f.is_file() for f in files):
        sys.exit(f"No pictures for {kind} in store/")

key = json.loads(os.environ["PLAY_SERVICE_ACCOUNT_JSON"])
credentials = service_account.Credentials.from_service_account_info(
    key, scopes=["https://www.googleapis.com/auth/androidpublisher"]
)
session = AuthorizedSession(credentials)

edit = check(session.post(API), "Opening an edit")["id"]
for language, listing in listings.items():
    check(session.put(f"{API}/{edit}/listings/{language}", json=listing), f"The {language} listing's text")
    print(f"{language}: {listing['title']}")
    for kind, files in IMAGES.items():
        check(session.delete(f"{API}/{edit}/listings/{language}/{kind}"), f"Removing the old {language} {kind}")
        for f in files:
            check(
                session.post(
                    f"{UPLOAD}/{edit}/listings/{language}/{kind}?uploadType=media",
                    data=f.read_bytes(),
                    headers={"Content-Type": "image/png"},
                ),
                f"Uploading {f} for {language}",
            )
        print(f"  {kind}: {len(files)}")
check(session.post(f"{API}/{edit}:validate"), "Checking the edit")
check(session.post(f"{API}/{edit}:commit"), "Saving the edit")
print("The store listing is saved.")
