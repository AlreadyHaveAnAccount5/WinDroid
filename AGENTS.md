# For AI agents working here

Read [CONTRIBUTING.md](CONTRIBUTING.md) first; its section "What must not come in" has no exceptions.

- **Where things are:** `README.md` has the table of folders, `docs/architecture.md` the overview, `docs/DESIGN.md` and `docs/research/NN-*.md`
  the reasons. Code comments refer to the notes by number and section, so keep the numbering. Each of these has a Chinese version,
  `*.zh-CN.md`: change both.
- **Never commit** anything from `work/` or `ref_program/`. Run `scripts/check_tree.py` before a commit.
- **Never press** *Accept* on Windows' licence, privacy or Cortana pages, by hand or by script, and never write the registry values that stand
  for it. Those answers belong to the person who uses the phone.
- **Never work on** Microsoft's licence or copy protection code, its keys, or ways around it. System information class 0x86 stays "not supported".
- **One Windows session per drive.** A second one destroys the registry journal.
- `kernel/driver/{umd,speaker,camera,forwarders}` and `apps/` are compiled into programs whose SHA-256 is pinned in `crates/w10m-image/profiles`. A change
  there, even of a comment, needs a new build, a test, and the new checksum.
- Say what was measured, what was read from code, and what is a guess. Report a test that was not run as not run.
