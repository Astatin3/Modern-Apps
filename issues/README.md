# Issues

Local bug tracker for this fork. One file per issue, `NNNN-short-slug.md`, numbered in the order the
issue is filed. Never reuse a number.

Each file starts with a fixed header block:

```
Status: open | fixed
Area: gallery | camera | photos | install | <module>
Commit: <short sha that fixed it, or "—" while open>
```

then `## Symptom`, `## Expected`, `## Actual`, `## Repro` (device/commands when it was observed),
`## Evidence` (file:line, logs, test names) and, when closed, `## Fix` (what changed and how it was
verified).

Rules:
- File an issue for every problem found that is not fixed in the same change; close it in the commit
  that fixes it by adding `Commit:` and a `## Fix` section.
- Quote real evidence (paths, symbols, commands, exit codes). No speculation presented as fact; label
  unverified hypotheses as such.
- Fixes land on `ma/main`; the tracker lives there too, so it always describes the current tree.
