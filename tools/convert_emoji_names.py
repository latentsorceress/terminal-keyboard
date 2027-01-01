#!/usr/bin/env python3
"""Usage: convert_emoji_names.py <CLDR common folder> <emoji.txt> <layouts folder> <output folder>

One file per language of the layouts, with a line for each emoji: the emoji, its name and its search words, separated by
tabs. On Fedora the CLDR folder is /usr/share/unicode/cldr/common.
"""
import os
import sys
import xml.etree.ElementTree as ET

cldr, emoji_file, layouts, output = sys.argv[1:]
# CLDR has the Norwegian ones under "no". The Portuguese layout is the European one
FILES = {'nb': ['no', 'nb'], 'pt': ['pt', 'pt_PT']}


def plain(emoji):
    return emoji.replace('\ufe0f', '')


emoji = open(emoji_file).read().split()
os.makedirs(output, exist_ok=True)
for language in sorted({name.removesuffix('.tsv').split('-')[0] for name in os.listdir(layouts)}):
    names, words = {}, {}
    for file in FILES.get(language, [language]):
        for folder in ('annotationsDerived', 'annotations'):
            path = f'{cldr}/{folder}/{file}.xml'
            if not os.path.exists(path):
                continue
            for item in ET.parse(path).iter('annotation'):
                text = ' '.join((item.text or '').split())
                if not text or '↑' in text:  # the same as in the parent language
                    continue
                if item.get('type') == 'tts':
                    names[plain(item.get('cp'))] = text
                else:
                    words[plain(item.get('cp'))] = [word.strip() for word in text.split('|')]
    lines = []
    for one in emoji:
        name = names.get(plain(one), '')
        rest = [word for word in dict.fromkeys(words.get(plain(one), [])) if word and word != name]
        if name or rest:
            lines.append('\t'.join([one, name, *rest]))
    with open(f'{output}/{language}.tsv', 'w') as file:
        file.write('\n'.join(lines) + '\n')
    print(language, len(lines), 'of', len(emoji))
