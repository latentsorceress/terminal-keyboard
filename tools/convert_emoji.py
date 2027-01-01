#!/usr/bin/env python3
"""Usage: convert_emoji.py <Unicode emoji-test.txt> <output>. One line per emoji group."""
import re
import sys

groups = []
for line in open(sys.argv[1]):
    if line.startswith('# group:'):
        groups.append([])
    match = re.match(r'([0-9A-F ]+?)\s*; fully-qualified', line)
    # Skin tone variants would make up most of the list
    if match and not re.search(r'1F3F[B-F]', match[1]):
        groups[-1].append(''.join(chr(int(code, 16)) for code in match[1].split()))
open(sys.argv[2], 'w').write('\n'.join(' '.join(group) for group in groups if group) + '\n')
print([len(group) for group in groups])
