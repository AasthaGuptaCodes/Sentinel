"""Set up the local server once and display its phone pairing code."""

from getpass import getpass
from pathlib import Path
import re
from secrets import token_urlsafe

ENV_FILE = Path(__file__).with_name(".env")


def show_pairing_code():
    for line in ENV_FILE.read_text(encoding="utf-8").splitlines():
        variable, _, value = line.partition("=")
        if variable == "SENTINEL_PAIRING_TOKEN" and re.fullmatch(r"[A-Za-z0-9_-]{43}", value):
            print("Phone pairing code (enter once in SENTINEL):")
            print(value)
            return
    raise SystemExit("No valid pairing code was found in backend/.env.")


def main():
    if not ENV_FILE.is_file():
        key = getpass("Paste your Google Maps Demo Key (hidden): ").strip()
        if not re.fullmatch(r"[A-Za-z0-9_-]{15,160}", key):
            raise SystemExit("That does not look like a Google Maps API key.")
        with ENV_FILE.open("x", encoding="utf-8") as config:
            config.write(f"SENTINEL_GOOGLE_ROUTES_KEY={key}\n")
            config.write(f"SENTINEL_PAIRING_TOKEN={token_urlsafe(32)}\n")
        print("Saved private server settings to backend/.env.")
    show_pairing_code()


if __name__ == "__main__":
    main()
