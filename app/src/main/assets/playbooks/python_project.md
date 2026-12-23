# Python project playbook

1. Check Python version, current directory, and existing project files.
2. Prefer the standard library. Use a virtual environment for third-party dependencies; install only the packages actually imported by the project.
3. Create source, README and minimal tests as appropriate. Run the script with representative input and capture its exit code.
4. Repair actionable failures, bounded to three attempts. Report exact output paths and any dependencies still needed.
