# Contributing to Iris

Thanks for helping improve **Iris**!

## Development Workflow

Iris follows a **strict module-by-module** development model:

1. Check [docs/IDEAS_AND_ROADMAP.md](docs/IDEAS_AND_ROADMAP.md) before starting work.
2. Focus on one module or scoped item at a time.
3. Log every architectural change, model selection, or implementation tradeoff in [docs/DECISIONS_AND_CHANGELOG.md](docs/DECISIONS_AND_CHANGELOG.md).
4. Verify builds before committing:
   - Android: `cd android; .\gradlew.bat assembleDebug --no-daemon`
   - Bridge server: `cd bridge-server; node --check server.mjs`

## Security

Never commit `.env`, `.bridge-token`, `android/local.properties`, keystores, or API keys.
