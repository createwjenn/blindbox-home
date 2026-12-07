"""Compatibility entry point for the Strawberry Dream House importer."""
import argparse
from pathlib import Path

from import_world_mesh import export

if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('source', type=Path)
    export(parser.parse_args().source)
