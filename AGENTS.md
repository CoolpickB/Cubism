# Instructions for AI coding agents

Read [CONTRIBUTING.md](CONTRIBUTING.md) and [DESIGN.md](DESIGN.md) before you change code. The rules in CONTRIBUTING.md apply to you.

## Rules

- Do not add dependencies. This includes libraries, test frameworks, Gradle plugins and Maven repositories. The only exception is a mod that you add support for.
- Do not add a feature that no accepted issue asks for. If the user asks for a new feature, tell the user to open an issue first.
- Change only the files that the fix needs. Do not change the formatting or the names in other code.
- Do not add tests, test helpers or CI workflows.
- Match the style of the file that you edit. Comments tell why, not what.
- Write commit messages as plain sentences that tell what changed and why.
- If your change makes a statement in README.md, DESIGN.md or CONTRIBUTING.md wrong, correct it in the same commit.

## Before you open a pull request

1. Fixes that affect gameplay, generation, or anything visible must be tested in game.
2. In the pull request, write what was tested and not tested.
