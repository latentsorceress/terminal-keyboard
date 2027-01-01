#!/usr/bin/env python3
"""Packs all words of an AOSP dictionary that are not in the word list into a Bloom filter.

Auto-correct uses it to leave rare words alone. It takes 1.5 bytes per word, and about 1 in 300 unknown
words is taken for a known one. KnownWords.kt reads it.

Usage: convert_known_words.py <all words, from build_word_lists.py> <word list in assets> <output>
"""
import sys

HASHES = 8


def fnv(word, seed):
    data = word.encode('utf-16-le')
    for i in range(0, len(data), 2):
        seed = ((seed ^ int.from_bytes(data[i:i + 2], 'little')) * 16777619) & 0xFFFFFFFF
    return seed ^ seed >> 15


def words(path):
    with open(path, encoding='utf-8') as file:
        return {line.split('\t')[0].lower() for line in file}


def main():
    new = words(sys.argv[1]) - words(sys.argv[2])
    size = len(new) * 3 // 2  # in bytes
    bits = bytearray(size)
    for word in new:
        first, step = fnv(word, 2166136261), fnv(word, 84696351)
        for i in range(HASHES):
            place = (first + i * step) % (size * 8)
            bits[place >> 3] |= 1 << (place & 7)
    with open(sys.argv[3], 'wb') as file:
        file.write(bits)
    print(sys.argv[3], size)


main()
