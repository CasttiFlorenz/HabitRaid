"""Run only the spend/withdrawal regression on disposable PostgreSQL and .NET 10 containers."""
import json
import os
import subprocess
import time
from pathlib import Path
from uuid import uuid4

ROOT = Path(__file__).resolve().parents[1]


def run(*args, check=True):
    result = subprocess.run(args, cwd=ROOT, text=True, encoding='utf-8', capture_output=True)
    if check and result.returncode:
        raise RuntimeError(result.stdout + result.stderr)
    return result


def main(entry='--spend-withdrawal', artifact='spend-withdrawal', prefix='habitraid-177-', database='spend_withdrawal', validate=None):
    out = ROOT / 'artifacts' / artifact
    out.mkdir(parents=True, exist_ok=True)
    name = prefix + uuid4().hex[:10]
    pg = name + '-db'
    sdk = name + '-runner'
    network_created = False
    try:
        run('docker', 'network', 'create', name)
        network_created = True
        run('docker', 'run', '-d', '--name', pg, '--network', name,
            '-e', 'POSTGRES_PASSWORD=disposable', 'postgres:17')
        for _ in range(45):
            if run('docker', 'exec', pg, 'pg_isready', '-U', 'postgres', check=False).returncode == 0:
                break
            time.sleep(1)
        else:
            raise TimeoutError('Disposable PostgreSQL did not become ready')
        connection = f'Host={pg};Username=postgres;Password=disposable;Database={database}'
        command = ['docker', 'run', '--rm', '--name', sdk, '--network', name,
            '--mount', f'type=bind,source={ROOT},target=/src', '-w', '/src',
            '-e', 'DOTNET_CLI_TELEMETRY_OPTOUT=1']
        cache = Path(os.environ.get('USERPROFILE', str(Path.home()))) / '.nuget/packages'
        if cache.exists():
            command += ['--mount', f'type=bind,source={cache},target=/root/.nuget/packages']
        command += ['mcr.microsoft.com/dotnet/sdk:10.0', 'dotnet', 'run',
            '--project', 'server/HabitRaid.Raids.Tests', '--artifacts-path', '/tmp/build',
            '--', entry, connection, f'/src/artifacts/{artifact}/results.json']
        result = run(*command, check=False)
        (out / 'execution.log').write_text(result.stdout + result.stderr, encoding='utf-8')
        if result.returncode:
            raise RuntimeError(result.stdout + result.stderr)
        report = json.loads((out / 'results.json').read_text(encoding='utf-8'))
        if validate:
            validate(report)
        else:
            assert report['status'] == 'passed' and len(report['cases']) == 3
        print(result.stdout)
        print(f'Results: artifacts/{artifact}/results.json')
    finally:
        run('docker', 'rm', '-f', sdk, check=False)
        run('docker', 'rm', '-f', pg, check=False)
        if network_created:
            cleanup = run('docker', 'network', 'rm', name, check=False)
            if cleanup.returncode:
                raise RuntimeError('Test network cleanup failed: ' + cleanup.stderr)


if __name__ == '__main__':
    main()
