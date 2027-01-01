#!/usr/bin/env python3
"""Extracts the most frequent words from an AOSP LatinIME version 2 binary dictionary.

Usage: convert_dictionary.py <main_xx.dict> <output> [word count]
Output: one "word<tab>frequency" line per word (frequency 1-255, logarithmic), sorted by word.
"""
import struct
import sys


def main():
    data = open(sys.argv[1], 'rb').read()
    limit = int(sys.argv[3]) if len(sys.argv) > 3 else 50000
    magic, version, _, body = struct.unpack('>IHHI', data[:12])
    assert magic == 0x9BC13AFE and version // 100 in (0, 2), (hex(magic), version)
    words = {}

    def char(pos):
        if data[pos] >= 0x20:
            return data[pos], pos + 1
        if data[pos] == 0x1F:
            return None, pos + 1
        return int.from_bytes(data[pos:pos + 3], 'big'), pos + 3

    stack = [(body, '')]
    while stack:
        pos, prefix = stack.pop()
        count = data[pos]
        pos += 1
        if count >= 0x80:
            count = (count & 0x7F) << 8 | data[pos]
            pos += 1
        for _ in range(count):
            flags = data[pos]
            pos += 1
            code, pos = char(pos)
            word = prefix + chr(code)
            if flags & 0x20:
                while True:
                    code, pos = char(pos)
                    if code is None:
                        break
                    word += chr(code)
            freq = 0
            if flags & 0x10:
                freq = data[pos]
                pos += 1
            size = flags >> 6
            if size:
                stack.append((pos + int.from_bytes(data[pos:pos + size], 'big'), word))
                pos += size
            if flags & 0x08:
                pos += int.from_bytes(data[pos:pos + 2], 'big')
            if flags & 0x04:
                more = True
                while more:
                    bigram = data[pos]
                    pos += 1 + (bigram >> 4 & 3)
                    more = bigram & 0x80
            # skip shortcut-only entries and words marked as offensive
            if freq and not flags & 0x03:
                words[word] = freq

    top = sorted(words.items(), key=lambda w: -w[1])[:limit]
    with open(sys.argv[2], 'w') as out:
        for word, freq in sorted(top):
            out.write(f'{word}\t{freq}\n')
    print(sys.argv[2], len(words), 'words, kept', len(top), 'min freq', top[-1][1])


main()
