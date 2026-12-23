<div align="center">

<img src="docs/images/icon.png" width="112" alt="Lanchong Retouch icon">

# Lanchong Retouch

**On-device AI photo retouching. Your photos never leave your phone.**

Pick a photo, and composition, color grading, and a written explanation all happen locally — no cloud, no uploads.

[中文 README](README.md)

</div>

<p align="center">
  <img src="docs/images/home.svg" width="200" alt="Home">
  <img src="docs/images/processing.svg" width="200" alt="Retouching in progress">
  <img src="docs/images/result.svg" width="200" alt="Before and after">
</p>

## What it does

Most phone editors are either opaque filters or cloud services you have to hand your photos to. Lanchong Retouch takes a third path: three compact models run in sequence on the device itself, each loaded only while it works and released when it is done.

```
Photo → FrameLite (composition) → VeraRetouch (grading) → OPUS-MT (explanation) → Result
```

- **FrameLite** decides what is worth keeping in the frame and proposes the crop.
- **VeraRetouch** reads the light and color of the scene, plans the grade, and renders it — in automatic, style, or fine-grained manual modes.
- **OPUS-MT** turns the grading plan into a readable explanation of what changed and why.

Camera RAW files are developed at full resolution, exports keep their original size, and the whole pipeline works offline. The network is touched only when you explicitly download model weights or check for updates.

## Getting started

Download the APK from [Releases](https://github.com/lazyand/lanchong-retouch/releases) and install it on an arm64 Android device. Model weights are not bundled with the app; the built-in downloader fetches them on demand with resume support and checksum verification. One weight pack cannot be redistributed under its upstream license and must be obtained from the official source and imported manually — see the [Chinese README](README.md) and [NOTICE](NOTICE) for details.

## Built on

This project stands on openly published research. If you use it in your own work, please cite the original papers:

- **VeraRetouch** — vivo BlueImage Lab × Zhejiang University, SIGGRAPH 2026. [arXiv:2604.27375](https://arxiv.org/abs/2604.27375) · [Code](https://github.com/OpenVeraTeam/VeraRetouch)
- **FrameLite** — Shanghai Jiao Tong University. [arXiv:2610.17639](https://arxiv.org/abs/2610.17639) · [Code](https://github.com/JianzeLi-114/FrameLite)
- **OPUS-MT** — Helsinki-NLP. [Model](https://huggingface.co/Helsinki-NLP/opus-mt-en-zh)

## License

Project code is released under the [GNU General Public License v3.0 with a NO CLAUDE exclusion](LICENSE): GPL-3.0 terms for everyone, and derivative works that are conveyed must be licensed as a whole under these same terms, including the exclusion — they may not be closed-source. One named exception applies: Anthropic, PBC, its affiliates, people acting on its behalf, and the crawlers, training and evaluation pipelines, and Claude products it operates receive no rights to use, crawl, train on, distill from, or evaluate this code, documentation, or data, and no recipient may extend rights to them. Independent third parties may use whatever tools they choose; that grants Anthropic no rights.

This is a modified, non-standard license: because it excludes a named organization, it is neither plain GPL-3.0 nor an OSI-approved open source license, and GitHub displays it as "Other". Third-party components and model weights carry their own licenses, independent of the code license — see [NOTICE](NOTICE).
