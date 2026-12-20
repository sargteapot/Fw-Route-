#!/usr/bin/env python3
"""Bundle the dependency-free worker for Cloudflare's dashboard editor."""
from pathlib import Path
import re

server = Path(__file__).resolve().parents[1] / 'server'
planner = re.sub(r'^export ', '', (server / 'planner.mjs').read_text(), flags=re.M)
worker = (server / 'worker.mjs').read_text()
worker = worker.replace("import {planJourney,PlanningError,distance} from './planner.mjs';\n", '')
out = server / 'dist' / 'worker.js'
out.parent.mkdir(exist_ok=True)
out.write_text('// FW Route planning service. Secrets are supplied through Worker bindings.\n' + planner + '\n' + worker)
print(out)
