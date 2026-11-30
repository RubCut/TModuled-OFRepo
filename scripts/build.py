#!/usr/bin/env python3
from pathlib import Path
import sys
from repository import build, ValidationError

if __name__ == "__main__":
    try:
        index = build(Path(__file__).resolve().parent.parent)
        print(f"Built dist/: {len(index['modules'])} module(s); app index: catalog.json")
    except (ValidationError, OSError) as error:
        print(f"Build failed: {error}", file=sys.stderr)
        sys.exit(1)
