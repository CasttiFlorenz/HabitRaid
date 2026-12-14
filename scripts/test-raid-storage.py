"""Run disposable PostgreSQL preflight and the authenticated raid-preparation regression."""

import argparse
import subprocess
import sys
import time
from pathlib import Path
from uuid import uuid4


ROOT = Path(__file__).resolve().parents[1]


def docker(*args, check=True):
    return subprocess.run(["docker", *args], cwd=ROOT, check=check, text=True, capture_output=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--api-image", help="Reuse a local published API image for the HTTP regression")
    args = parser.parse_args()
    name = f"habitraid-raid-storage-{uuid4().hex[:10]}"
    try:
        docker("run", "--rm", "-d", "--name", name, "-e", "POSTGRES_PASSWORD=disposable",
               "-p", "127.0.0.1::5432", "postgres:17")
        for _ in range(60):
            result = docker("exec", name, "pg_isready", "-h", "127.0.0.1", "-U", "postgres", check=False)
            if result.returncode == 0:
                break
            time.sleep(1)
        else:
            raise TimeoutError("Disposable PostgreSQL did not start")
        host, port = docker("port", name, "5432/tcp").stdout.strip().rsplit(":", 1)
        if host != "127.0.0.1":
            raise ValueError("Expected the PostgreSQL port to bind to loopback")
        subprocess.run(["dotnet", "run", "--project", "server/HabitRaid.Raids.Tests", "--", port],
                       cwd=ROOT, check=True)
    finally:
        docker("rm", "-f", name, check=False)

    http = [sys.executable, "scripts/test-raid-preparation.py"]
    if args.api_image:
        http.extend(["--api-image", args.api_image])
    subprocess.run(http, cwd=ROOT, check=True)


if __name__ == "__main__":
    main()
