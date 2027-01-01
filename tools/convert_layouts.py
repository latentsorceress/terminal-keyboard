#!/usr/bin/env python3
"""Converts the key maps of the original Hacker's Keyboard to app/src/main/assets/layouts.

Usage: convert_layouts.py <res folder of the original app> <output folder>

Get that folder from https://github.com/klausw/hackerskeyboard: git archive 9202d9d app/src/main/res
Output: one file per layout, with a line per key: position, normal, shifted, long-press characters.
"""
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ROWS = (['tlde'] + [f'ae{i:02}' for i in range(1, 13)]
        + [f'ad{i:02}' for i in range(1, 13)] + ['bksl']
        + [f'ac{i:02}' for i in range(1, 12)]
        + ['lsgt'] + [f'ab{i:02}' for i in range(1, 11)] + ['space'])


def unescape(text):
    """Undoes Android string resource escaping."""
    text = (text or '').strip()
    if len(text) > 1 and text[0] == text[-1] == '"':
        text = text[1:-1]
    return re.sub(r'\\(u[0-9a-fA-F]{4}|.)',
                  lambda m: chr(int(m[1][1:], 16)) if len(m[1]) == 5 else m[1], text)


def strings(folder):
    result = {}
    for name in ('donottranslate-altchars.xml', 'donottranslate-keymap.xml'):
        path = folder / name
        if path.exists():
            for node in ET.fromstring(path.read_text().replace('\ufeff', '')).iter('string'):
                result[node.get('name')] = ''.join(node.itertext())
    return result


def main():
    res, out = Path(sys.argv[1]), Path(sys.argv[2])
    out.mkdir(parents=True, exist_ok=True)
    default = strings(res / 'values')
    folders = {'en': None}
    for folder in sorted(res.glob('values-*')):
        if (folder / 'donottranslate-keymap.xml').exists():
            folders[folder.name[7:].replace('-r', '-')] = folder
    folders.pop('iw', None)  # the same as "he", which is what Android calls it now
    for tag in folders:
        merged = dict(default)
        merged.update(strings(res / f'values-{tag.split("-")[0]}'))
        if '-' in tag:
            merged.update(strings(res / f'values-{tag.replace("-", "-r")}'))

        def value(name, depth=0):
            raw = merged.get(name, '')
            if raw.strip().startswith('@string/') and depth < 5:
                return value(raw.strip()[8:], depth + 1)
            return unescape(raw)

        lines = []
        for key in ROWS:
            fields = [value(f'key_{key}_{part}') for part in ('main', 'shift', 'alt')]
            if fields[0].startswith('Mod'):  # layer keys of Neo2 that never did anything
                fields = [''] * 3
            assert not any(c in f for f in fields for c in '\t\n'), (tag, key, fields)
            lines.append('\t'.join([key] + fields))
        (out / f'{tag}.tsv').write_text('\n'.join(lines) + '\n')
    print(len(folders), 'layouts:', ' '.join(folders))


main()
