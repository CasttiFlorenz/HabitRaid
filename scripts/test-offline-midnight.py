"""#224 controlled-server-clock integration; reuse disposable PostgreSQL/.NET runner."""
import importlib.util
from pathlib import Path
spec=importlib.util.spec_from_file_location('runner',Path(__file__).with_name('test-spend-withdrawal.py'))
runner=importlib.util.module_from_spec(spec);spec.loader.exec_module(runner)

def validate(report):
    assert report['status']=='passed' and len(report['cases'])==2

if __name__=='__main__':
    runner.main('--offline-midnight','offline-midnight','habitraid-offline-midnight-','offline_midnight',validate)
