# Git project playbook

1. Clone only a repository the user named or a verified repository that is genuinely required by the requested task.
2. Inspect repository URL, README, license, default branch, project files and size before cloning/building.
3. Use a new destination folder. Do not overwrite an existing directory or discard local changes.
4. Prefer pinned tags/releases for reproducibility. Report the exact commit/tag used.
5. Inspect the repository's own build instructions and preserve its toolchain. Run the lightest relevant tests, then build and verify the requested output.
