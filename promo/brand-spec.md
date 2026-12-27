# Qingning Music Ecosystem Brand Spec

## Identity assets

- Logo: `assets/qingning-logo.png` (user supplied)
- Product screenshots: `assets/home.jpg`, `assets/player.jpg`, `assets/settings.jpg`, `assets/pad-home.jpg`, `assets/tv-home.jpg`, `assets/phone-home.jpg`, `assets/phone-player.jpg`, `assets/car-driving.jpg`, `assets/lyrics.jpg`, `assets/web-downloads.jpg`

## Editorial system

- Visual language: independent music label / product catalogue / editorial spread
- Palette: warm paper `#F2EEE7`, ink `#151515`, muted ink `#6D6963`, brand red `#E51B3E`, pale red `#F4D8D9`, rule `#D7D0C6`
- Typography: Manrope for Latin display, Microsoft YaHei / PingFang SC for Chinese copy, monospace for section labels
- Spacing: 8px base unit, generous 64–128px section rhythm
- Radius: 0–4px; screenshots use 2px frames
- Motion: 180ms ease for hover, low-intensity reveal, reduced-motion fallback
- Image treatment: real UI screenshots only, native aspect ratio, thin ink frame, no generative UI replacement

## Content promise

让听歌更自由。自建 NAS 曲库，多终端共用；无广告、无会员、全开源，安全可靠。

## Design read

- Mode: redesign / overhaul; preserve logo, real product screenshots, page anchors and GitHub / release destinations.
- Audience: NAS owners who want an independent, self-hosted music library.
- Dials: visual variance 7/10, motion 2/10, density 5/10, asset dependence 9/10, brand fidelity 10/10.
- Narrative: listening frustrations → self-hosted solution → playback features → endpoints → open-source trust → download.
- Viewing context: phone and laptop; large Chinese titles, compact metadata, full-proportion screenshots.
- Screenshot preview: click or keyboard activation, Escape / backdrop close, focus restoration.

## Technology refresh

- Active direction: dark graphite product interface, subtle precision grid, brand-red edge light, real screenshot frames.
- Palette: canvas #0A0C10, panel #11151C, text #F2F4F8, muted #A0A9B8, line #29303C, brand button #E51B3E, luminous accent #FF4262.
- Typography: Manrope with Microsoft YaHei / PingFang SC; DM Mono for technical labels.
- Radius: 6px buttons, 8–10px product panels; spacing based on 8px.
- Mode: visual overhaul authorized by request for a more technological appearance; existing content, identity, anchors and preview interactions retained.
- Dials: variance 7, motion 6, density 5, asset dependence 9, brand fidelity 9.
- Motion: one-time 30px reveals (18px mobile), 0–320ms stagger, 800ms easing cubic-bezier(.22,1,.36,1); desktop hero parallax limited to a few dozen pixels.
- Scroll behavior: native scroll, sticky translucent navigation, reading progress, active section marker. No scroll interception or pinned content.
- Accessibility: content visible without JavaScript or IntersectionObserver; prefers-reduced-motion disables transitions, connector animation and parallax. Keyboard focus makes pending reveal content visible.
- Performance: passive scroll event, requestAnimationFrame batching, IntersectionObserver for entry and connector visibility; no animation libraries.
- Editorial rollback: the earlier editorial layout files were removed after the technology refresh; only index.html / styles.css / script.js remain.


## Highlighted cast story

The fifth chapter gives Xiaomi Xiao Ai speaker casting its own product story. The copy reflects the repository implementation: choose a bound speaker, push the current track, and keep playback state, progress, lyrics and volume in sync; pause, resume, skip, stop and hand playback back to the local player are called out as capabilities. The console is a communication diagram, not a fabricated product screenshot.
