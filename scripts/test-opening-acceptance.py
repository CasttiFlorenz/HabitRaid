"""Run opening snapshots, affordable victory and three-player midnight acceptance."""
import importlib.util
from pathlib import Path

spec=importlib.util.spec_from_file_location('runner',Path(__file__).with_name('test-spend-withdrawal.py'))
runner=importlib.util.module_from_spec(spec)
spec.loader.exec_module(runner)

def validate(report):
    assert report['status']=='passed' and len(report['rounds'])==3 and len(report['nights'])==2

if __name__=='__main__':
    runner.main('--opening-acceptance','opening-acceptance','habitraid-opening-','opening_acceptance',validate)
