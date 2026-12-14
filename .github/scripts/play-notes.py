"""Turns a version's CHANGELOG.md section (Markdown) into Google Play's "What's new": plain text, at most 500
characters. Longer notes keep only their first whole bullets: the repository becomes private, so there is no public
page with the full notes to point to.

Usage: play-notes.py <notes.md>  (prints the Play text)
"""
import re
import sys

LIMIT = 500

text = open(sys.argv[1], encoding="utf-8").read()
text = re.sub(r"[*`]", "", text)  # Bold and code marks: Play shows plain text.
text = re.sub(r"^#+ ", "", text, flags=re.MULTILINE)
text = re.sub(r"\n(?! *[-*] ) +", " ", text).strip()  # A bullet that wraps onto a second line (not a sub-bullet).
if len(text) > LIMIT:
    room = text[:LIMIT]
    cut = room.rfind("\n")  # Whole bullets only.
    text = (room[:cut] if cut > 0 else room[: room.rfind(" ")] + "…").rstrip()
print(text)
