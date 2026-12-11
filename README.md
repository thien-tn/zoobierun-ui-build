# UI build workspace (temporary)

Temporary workspace for building and reviewing the app UI with GitHub Actions (Android, Wear OS, iOS, watchOS).
It is a trimmed snapshot: app source under `native/`, the voice clips the build bundles (`public/voice`) and
`src/voice_packs.json`. Release signing, store documents and deployment are not part of this repository.

- `Android (native)`: unit tests + debug APKs.
- `Android screenshots (emulator)` / `Wear OS screenshots (emulator)`: screenshots printed to the job log.
- `iOS + watchOS (native)`: simulator tests; screenshots when run with the `screens` input.

Fonts: Be Vietnam Pro, SIL Open Font License 1.1 (`native/androidApp/licenses/`).
