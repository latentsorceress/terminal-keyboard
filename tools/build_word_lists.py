#!/usr/bin/env python3
"""Builds app/src/main/assets/words from the word counts of wordfreq and the capitals of the AOSP dictionaries.

wordfreq (https://github.com/rspeer/wordfreq) knows how common words are today, but it is all lowercase and has common
misspellings. So a word is only taken if the AOSP dictionary or hunspell has it, or if it is common and not one typo
away from a much more common word.

Usage: build_word_lists.py <folder with wordfreq's *.msgpack.gz> <folder with convert_dictionary.py output> <assets> <output for all words>
Afterwards run convert_known_words.py for every language, with all words and the word list.
"""
import gzip
import re
import struct
import subprocess
import sys
import unicodedata
from pathlib import Path

COUNT = 75000
COMMON = 300  # 100 * Zipf frequency, so once per million words
FAR_MORE_COMMON = 130
LANGUAGES = {
    'en-US': 'en', 'en-GB': 'en', 'de': 'de', 'es': 'es', 'fr': 'fr', 'it': 'it', 'pt-PT': 'pt', 'ru': 'ru', 'sv': 'sv',
    'tr': 'tr',
}
HUNSPELL = {'en-US': 'en_US', 'en-GB': 'en_GB'}
# Newer names, which neither dictionary has
CAPITALS = {w.lower(): w for w in (
    'GitHub GitLab TikTok WhatsApp YouTube Reddit Instagram Spotify Netflix Airbnb Bitcoin Ethereum COVID Wi-Fi iPhone '
    'iPad Android Linux Ubuntu Debian Fedora Kubernetes Docker Firefox Chrome Gmail LinkedIn PayPal Twitter Facebook '
    'Tinder Uber Tesla Nintendo PlayStation Xbox Minecraft Fortnite Pokémon Marvel Disney Amazon Google Microsoft '
    'Samsung OpenAI ChatGPT Brexit Obama Trump Biden Putin Zelensky Snapchat Telegram Patreon Twitch Wikipedia'
).split()}

# Too rare or too new for the counts, but useful to someone with a terminal
EXTRA = 'sudo json yaml backend localhost chatbot podman gitlab regex config configs admin repo repos plugin plugins'.split()
# Known, so never corrected, but not suggested either. The AOSP dictionaries leave them out, too.
RUDE = re.compile(
    r"(mother)?fuck|(bull)?shit|cunt|asshole|bitch|dickhead|goddamn|porn|nigg|fagg|whore|slut|scheiss|scheiß|arschl|fick|fotze|"
    r"hure|mierda|puta|puto|joder|coño|carajo|polla|follar|culo|merde|putain|bordel$|foutre|cul$|bite$|salope|enculé|connard|"
    r"cazz|stronz|coglion|merd|troia$|vaffanculo|puttana|porra|caralho|foder|foda|cona$|хуй|хуе|пизд|бля|еба|ёба|ебу|сука$|суки$|"
    r"helvete|jävla|jävlar|knull|kuk$|fitta|skit$|hora$|orospu|siktir|sikt|sikiş|amcık|göt$|yarrak|lesbo|milf|xxx|https?$|www"
)


def bare(word):
    """Without accents, to recognize words whose accents were left out."""
    text = unicodedata.normalize('NFD', word.replace('ß', 'ss').replace('ı', 'i'))
    return ''.join(c for c in text if not unicodedata.combining(c))


def unpack(data):
    """As much of MessagePack as these files use."""
    position = 0

    def take(count):
        nonlocal position
        position += count
        return data[position - count:position]

    def value():
        kind = take(1)[0]
        if kind < 0x80:
            return kind
        if kind < 0x90:
            return {value(): value() for _ in range(kind & 15)}
        if kind < 0xa0:
            return [value() for _ in range(kind & 15)]
        if kind < 0xc0:
            return take(kind & 31).decode()
        if kind in (0xd9, 0xda, 0xdb):
            size = {0xd9: '>B', 0xda: '>H', 0xdb: '>I'}[kind]
            return take(struct.unpack(size, take(struct.calcsize(size)))[0]).decode()
        if kind in (0xdc, 0xdd):
            size = {0xdc: '>H', 0xdd: '>I'}[kind]
            return [value() for _ in range(struct.unpack(size, take(struct.calcsize(size)))[0])]
        raise ValueError(hex(kind))

    return value()


def counts(folder, language):
    """Words with 100 * their Zipf frequency."""
    path = folder / f'large_{language}.msgpack.gz'
    if not path.exists():
        path = folder / f'small_{language}.msgpack.gz'
    header, *buckets = unpack(gzip.decompress(path.read_bytes()))
    assert header == {'format': 'cB', 'version': 1}, header
    return {unicodedata.normalize('NFC', word): 900 - centibels for centibels, words in enumerate(buckets) for word in words}


def spelled_right(words, dictionary):
    out = subprocess.run(['hunspell', '-d', dictionary, '-i', 'utf-8', '-l'], input='\n'.join(words), text=True,
                         capture_output=True, check=True).stdout
    return set(words) - set(out.split('\n'))


def one_typo(a, b):
    if abs(len(a) - len(b)) > 1:
        return False
    i = 0
    while i < min(len(a), len(b)) and a[i] == b[i]:
        i += 1
    return a[i + 1:] == b[i + 1:] or a[i + 1:] == b[i:] or a[i:] == b[i + 1:] or (
        a[i:i + 2] == b[i:i + 2][::-1] and a[i + 2:] == b[i + 2:])


def main():
    frequencies, dictionaries, assets = map(Path, sys.argv[1:4])
    for tag, language in LANGUAGES.items():
        zipf = counts(frequencies, language)
        zipf = {w: z for w, z in zipf.items() if re.fullmatch(r"[^\W\d_]+(?:'[^\W\d_]+)*", w)}
        with open(dictionaries / f'main_{tag}.tsv', encoding='utf-8') as file:
            old = [(w, int(f)) for w, f in (line.rstrip('\n').split('\t') for line in file)]
        lower = (lambda w: w.replace('I', 'ı').replace('İ', 'i').lower()) if language == 'tr' else str.lower
        spellings = {}
        for word, frequency in sorted(old, key=lambda x: -x[1]):
            spellings.setdefault(lower(word), []).append(word)
        if language == 'de':
            # wordfreq counts ß as ss
            for word in [w for w in spellings if 'ß' in w]:
                plain = word.replace('ß', 'ss')
                if plain in zipf:
                    zipf[word] = max(zipf.get(word, 0), zipf[plain] if plain not in spellings else zipf[plain] - 30)
                    if plain not in spellings:
                        del zipf[plain]
        for word, name in CAPITALS.items():
            spellings[word] = [name]

        unknown = [w for w in zipf if w not in spellings]
        if tag in HUNSPELL:
            right = spelled_right(unknown, HUNSPELL[tag])
            titles = spelled_right([w.capitalize() for w in unknown if w not in right], HUNSPELL[tag])
            for word in unknown:
                if word in right:
                    spellings[word] = [word]
                elif word.capitalize() in titles and len(word) > 2:
                    spellings[word] = [word.capitalize()]
            for word in EXTRA:
                spellings.setdefault(word, [word])
        # Longer words that are common enough, but not when they look like a misspelling
        near = {}
        for word in sorted(zipf, key=lambda w: -zipf[w])[:60000]:
            if word in spellings:
                for i in range(len(word) + 1):
                    near.setdefault(word[:i] + word[i + 1:], []).append(word)
        added = []
        # Russian is normally written without the dots of ё
        accented = set() if language == 'ru' else {bare(w) for w in spellings}
        for word in unknown:
            if word in spellings or zipf[word] < COMMON or len(word) < 3 or bare(word) in accented:
                continue
            candidates = {c for i in range(len(word) + 1) for c in near.get(word[:i] + word[i + 1:], [])}
            if not any(zipf[c] - zipf[word] >= FAR_MORE_COMMON and one_typo(word, c) for c in candidates):
                # Names keep their capital before an ending, as in "Ankara'da"
                stem, mark, ending = word.partition("'")
                name = spellings.get(stem, [stem])[0] if mark else ''
                spellings[word] = [name + mark + ending if name[:1].isupper() else word]
                added.append(word)

        in_old = {lower(w) for w, _ in old}
        rude = {w for w in spellings if w not in in_old and RUDE.match(w)}
        everything = [spelling for word in spellings for spelling in spellings[word]]
        (Path(sys.argv[4]) / f'{tag}.tsv').write_text(''.join(f'{w}\t1\n' for w in everything), encoding='utf-8')

        ranked = sorted((w for w in zipf if w in spellings and w not in rude), key=lambda w: -zipf[w])
        ranked += [lower(w) for w, _ in sorted(old, key=lambda x: -x[1]) if lower(w) not in zipf]
        ranked = list(dict.fromkeys(ranked))[:COUNT]
        if tag in HUNSPELL:
            ranked = [w for w in ranked if w not in EXTRA]
            ranked[40000:40000] = EXTRA
        # The app's rules are made for the scale of the AOSP dictionaries, so the ranks get their values
        scale = sorted((f for _, f in old), reverse=True)
        lines = []
        for rank, word in enumerate(ranked):
            for i, spelling in enumerate(spellings[word][:2]):
                lines.append(f'{spelling}\t{max(1, scale[min(rank, len(scale) - 1)] - i)}\n')
        lines.sort()
        (assets / 'words' / f'{tag}.tsv').write_text(''.join(lines), encoding='utf-8')
        print(tag, len(zipf), 'counted,', len(lines), 'taken,', len(added), 'only because they are common, such as',
              ' '.join(sorted(added, key=lambda w: -zipf[w])[:25]), '...', ' '.join(sorted(added, key=lambda w: zipf[w])[:25]))


main()
