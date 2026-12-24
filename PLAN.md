# Personal Chinese Reader (Readibu-like) — Feature Plan

Goal: personal-use Android app emulating Readibu's core reading experience, clean-room.

## Core (MVP)
- Library: paste text, open URL (reader mode), import TXT/EPUB
- Reader: tap word/character -> popup dictionary (CC-CEDICT offline)
- Word segmentation (longest-match against dictionary)
- Pinyin above characters (toggle), tone colours (toggle)
- Simplified <-> Traditional conversion
- Text-to-speech (Android TTS, zh-CN / zh-TW)
- Save words + sentence context; word list
- Bookmarks, reading position, font size, dark mode

## Phase 2
- PDF import
- HSK level tagging / known-word highlighting
- Sentence translation (on-device or API, user key)
- Anki export (.apkg / CSV)
- Web-novel site adapters (specific sites user reads)
- Offline caching of chapters, next-chapter navigation

## Phase 3
- Zhuyin display
- Quiz/flashcard mode from saved words
- Sync/backup (export/import file)
- Statistics: characters read, words saved

## Tech
- Kotlin + Jetpack Compose, Room, single APK sideload
- Dictionary: CC-CEDICT (CC BY-SA), bundled SQLite
- Conversion: OpenCC tables or character mapping

## Open questions
- Simplified or Traditional primary? Pinyin or Zhuyin?
- Main source: web novels (which sites?), EPUBs, or pasted text?
- HSK level / known-word tracking wanted?
- Anki user?

## User decisions (24 Dec 2026)
- Primarily Simplified Chinese.
- Tap word/character -> translation popup (core interaction).
- Double-tap / long-press -> translate full sentence.
- General-purpose sources (not site-specific adapters first): paste, URL, TXT/EPUB.
- Pinyin display: toggle.
- Save words with export (CSV/Anki).
- Sentence translation: on-device ML Kit proposed.
