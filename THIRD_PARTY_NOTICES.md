# Third-party notices

Songs itself is MIT licensed. It depends on the following open-source
projects, each under its own licence. Versions are pinned in `requirements.lock.txt`
and `package-lock.json`. Python licences were checked against installed package metadata (pip, `importlib.metadata`) and JavaScript ones against `node_modules/*/package.json`; re-check when you upgrade.

## Python
| Package | Licence |
|---|---|
| Flask, Werkzeug, Jinja2, MarkupSafe, itsdangerous, click | BSD-3-Clause |
| blinker | MIT |
| waitress | ZPL-2.1 |
| mutagen | GPL-2.0-or-later |
| Pillow | MIT-CMU (HPND) |
| argon2-cffi, argon2-cffi-bindings | MIT |
| PyJWT | MIT |
| cryptography | Apache-2.0 OR BSD-3-Clause |
| cffi | MIT-0 |
| pycparser | BSD-3-Clause |
| requests | Apache-2.0 |
| urllib3, charset-normalizer | MIT |
| idna | BSD-3-Clause |
| certifi | MPL-2.0 |
| pytest, pluggy, iniconfig | MIT (dev/test only) |
| packaging | Apache-2.0 OR BSD-2-Clause (dev/test only) |
| Pygments | BSD-2-Clause (dev/test only) |

Note: mutagen is GPL-2.0-or-later. Songs uses it as an unmodified library at
runtime and does not ship or bundle it; if you redistribute a combined bundle,
review the GPL obligations.

## JavaScript (frontend)
| Package | Licence |
|---|---|
| react, react-dom | MIT |
| react-router-dom | MIT |
| vite, @vitejs/plugin-react, vitest | MIT |
| @playwright/test | Apache-2.0 |
| @axe-core/playwright, axe-core | MPL-2.0 |

## External programs (not bundled)
- FFmpeg / ffprobe: LGPL-2.1+ or GPL-2.0+ depending on how your build is configured. Songs
  runs it as a separate process and does not include it.

## Fonts (bundled in `frontend/public/fonts/`, served by the app)
| Font | Licence |
|---|---|
| Fraunces (latin, latin-ext) | SIL Open Font License 1.1 — see `frontend/public/fonts/OFL.txt` |
| Work Sans (latin, latin-ext) | SIL Open Font License 1.1 — see `frontend/public/fonts/OFL.txt` |

## Programs Songs downloads and runs as helpers
Songs does not ship these. On first start it downloads them (pinned versions, checked against SHA-256 sums or a commit id in `bundled.py`) into its data folder and runs them, unmodified, as separate processes.

| Program | Version | Licence | Source |
|---|---|---|---|
| Navidrome | 0.65.0 | GPL-3.0 | https://github.com/navidrome/navidrome |
| Downtify | 3.16.1 | AGPL-3.0 | https://github.com/henriquesebastiao/downtify |
| Deno | 2.9.9 | MIT | https://github.com/denoland/deno |
| uv | 0.14.0 | MIT OR Apache-2.0 | https://github.com/astral-sh/uv |

Downtify's own Python packages are installed from PyPI as listed in its `requirements.txt`. Downtify downloads music from
services such as YouTube Music; whoever uses it is responsible for having the rights to what they download.
