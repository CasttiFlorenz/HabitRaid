"""#222 exact three-player nightly damage; reuse the disposable .NET/PostgreSQL runner."""
import importlib.util
from pathlib import Path
spec=importlib.util.spec_from_file_location('runner',Path(__file__).with_name('test-spend-withdrawal.py'))
runner=importlib.util.module_from_spec(spec);spec.loader.exec_module(runner)
def validate(report):
    assert report['status']=='passed' and len(report['cases'])==4

if __name__=='__main__':
    runner.main('--night-acceptance','night-acceptance','habitraid-night-acceptance-','night_acceptance',validate)
