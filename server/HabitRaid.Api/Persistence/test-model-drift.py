"""Confirm EF's pending-model check rejects an isolated model-only edit."""

import os
from pathlib import Path
import shutil
import subprocess
import tempfile

project = Path(__file__).resolve().parents[1]
root = project.parents[1]


def main():
    with tempfile.TemporaryDirectory(prefix="habitraid-ef-drift-") as temp:
        copy = Path(temp) / project.name
        shutil.copytree(project, copy, ignore=shutil.ignore_patterns("bin", "obj"))
        model = copy / "Persistence" / "HabitRaidDbContext.cs"
        original = model.read_text(encoding="utf-8")
        source = "Property(account => account.Email).HasMaxLength(254)"
        if original.count(source) != 1:
            raise AssertionError("Expected one email length mapping for the fault fixture")
        model.write_text(original.replace(source, source.replace("254", "253")), encoding="utf-8")
        subprocess.run(["dotnet", "restore", str(copy)], cwd=root, check=True)
        check = subprocess.run(
            ["dotnet", "ef", "migrations", "has-pending-model-changes",
             "--project", str(copy), "--context", "HabitRaidDbContext"],
            cwd=root,
            env={**os.environ, "DOTNET_CLI_UI_LANGUAGE": "en-US"},
            capture_output=True,
            text=True,
            encoding="utf-8",
        )
        output = check.stdout + check.stderr
        if check.returncode != 1 or "Changes have been made to the model" not in output:
            raise AssertionError(f"Expected EF to detect a model-only change, got {check.returncode}:\n{output}")
        print("EF rejected the model-only change.")


if __name__ == "__main__":
    main()
