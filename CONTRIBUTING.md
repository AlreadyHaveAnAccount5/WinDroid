# Contributing

Reports from real phones help most: which phone, which Android, how far Windows came, and the log.

## What must not come in

- **Files of Microsoft's**, whole or in part: programs, DLLs, packages, registry hives, symbols, disassembly, fonts, pictures. That
  goes for issues and pull requests, too. `scripts/check_tree.py` finds the usual kinds; GitHub Actions runs it.
- **Ways around licences and copy protection**: keys, patched checks, made-up licences or device identities, private licence code
  of Microsoft's. Pull requests and questions about it are closed.
- **Changed files of Windows.** They stay as they are on the drive. Where the kernel has to change something in memory, it is listed
  in [docs/DESIGN.md](docs/DESIGN.md), section 3.3.
- Code from leaked sources, or written while looking at them.

How Windows behaves was found out from public documentation, public symbols, and by watching and reading the programs of the image
as far as interoperability needs it. When you add something, say in the comment or in the notes how you know it. The notes mark
this as measured, read from code, or inferred.

## Code

- Match the code around it. Comments say why, not what.
- A system call without an implementation reports itself in the log and fails; it never pretends to have worked.
- Kernel changes come with a test in `kernel/tests` if a small Windows program can show the difference.
- Texts that users see exist in English and Simplified Chinese (`app/src/main/res/values`, `values-zh-rCN`).

## Before a pull request

```
for c in crates/*/; do cargo test --locked --manifest-path "$c/Cargo.toml"; done
kernel/scripts/build.sh
(cd app && ./gradlew assembleRelease)
scripts/check_tree.py
```

Say what you ran and what you saw, on which phone or virtual machine, and what you could not test. If an AI wrote part of it, say
which one.

## Licence and sign-off

WinDroid is under the GNU GPL, version 3 ([LICENSE](LICENSE)). You keep your copyright, and everyone receives your work under that
licence. Third-party code keeps its own ([THIRD-PARTY.md](THIRD-PARTY.md)).

Sign off your commits (`git commit -s`). The line certifies the [Developer Certificate of Origin](https://developercertificate.org):
that you may contribute the work under this licence. GitHub's noreply address is fine.
