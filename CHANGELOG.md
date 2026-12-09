# Changelog

Formato basado en [Keep a Changelog](https://keepachangelog.com/es-ES/1.1.0/).
Versionado según [SemVer](https://semver.org/lang/es/).

El proyecto está en `0.x`: **cualquier cambio puede romper el formato de salida**
antes de `1.0.0`.

## [Unreleased]

### Añadido
- Documento de feature ODD para el motor ISO-BMFF (`odd/tasks/iso-bmff-engine.md`).
- Registro de decisiones de ingeniería (`investigation.md`).
- `UNLICENSE` (The Unlicense), `.editorconfig` (4 espacios), `.gitattributes`, `.gitignore`.
- `SECURITY.md` con política de reporte y severidades.

### Decidido
- `minSdk = 29` — un solo camino de escritura, cero permisos de runtime.
- Distribución escalonada: GitHub Releases + Obtainium en `0.x`, F-Droid al llegar a `1.0`.
- Sin FFmpeg, NDK ni dependencias nativas.

## [0.0.0] — no publicado

Sin releases todavía. La aplicación no compila todavía: falta el toolchain.

[Unreleased]: https://github.com/Kat404/MetaExorcist/compare/v0.0.0...HEAD
[0.0.0]: https://github.com/Kat404/MetaExorcist/releases/tag/v0.0.0