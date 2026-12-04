#!/usr/bin/env python3
"""Campaña de hilos y de la serie de optimizaciones de V4 sobre la red de prueba (net_3_omega, 146.930 nodos).

Completa lo que el Cap. 8.13 de la tesis declara faltante: series primarias de 1, 2, 4, 8 y 16 hilos con
repeticiones. También repite la serie v1-v10 del Cuadro 21 para tener registro primario de cada fila.

    python3 correr.py --plan hilos   # V4-C y V4 Java v10 con 1, 2, 4, 8, 10 y 16 hilos, 10 repeticiones
    python3 correr.py --plan serie   # v1, v2, v3, v4, v5, v10 (1 hilo) y V4-C (1 hilo), 3 repeticiones
    python3 correr.py --plan todo

Compila V4 desde el commit actual del repositorio (git archive), corre cada configuración en un proceso nuevo,
intercala las configuraciones en cada ronda (orden aleatorio con semilla fija) y guarda el log de cada corrida.
Solo usa la biblioteca estándar.
"""
import argparse
import csv
import json
import os
import platform
import random
import re
import shutil
import statistics
import subprocess
import sys
import tempfile
import time
from datetime import datetime
from pathlib import Path

AQUI = Path(__file__).resolve().parents[1]


def raiz_tesis():
    if os.environ.get('RAIZ_TESIS'):
        return Path(os.environ['RAIZ_TESIS']).resolve()
    for d in AQUI.parents:
        if (d / 'V4 - reachability-tree-algo').is_dir():
            return d
    sys.exit('No encuentro la raíz de la tesis. Usá RAIZ_TESIS=/ruta/a/intentos')


ROOT = raiz_tesis()
V4 = ROOT / 'V4 - reachability-tree-algo'
BUILD = AQUI / 'build'
LOGS = AQUI / 'logs'
RED = 'nets/net_3_omega.json'
NODOS_ESPERADOS = 146930
LOTE = 100

JAVA_SERIE = {
    'v1': 'CoverabilityTreeAlgorithm_v1_Od2_string',
    'v2': 'CoverabilityTreeAlgorithm_v2_Od_string',
    'v3': 'CoverabilityTreeAlgorithm_v3_parent_pointer_instrumented',
    'v4': 'CoverabilityTreeAlgorithm_v4_parent_pointer_uninstrumented',
    'v5': 'CoverabilityTreeAlgorithm_v5_sequential',
    'v10': 'CoverabilityTreeAlgorithm_v10_batch_parallel',
}
# Valores del Cuadro 21 de la tesis (tab:metricas_detalladas), otra máquina y otra campaña.
CUADRO21 = {('serie', 'v1'): 178648, ('serie', 'v2'): 177788, ('serie', 'v3'): 25959, ('serie', 'v4'): 5531,
            ('serie', 'v5'): 3441, ('serie', 'v10'): 1849, ('serie', 'c'): 1249,
            ('java', 1): 1849, ('java', 2): 1687, ('java', 4): 1598, ('java', 8): 1549,
            ('c', 1): 1249, ('c', 4): 912, ('c', 8): 857}


def sh(cmd, **kw):
    return subprocess.run(cmd, check=True, capture_output=True, text=True, **kw).stdout.strip()


def compilar():
    if BUILD.exists():
        shutil.rmtree(BUILD)
    fuente = BUILD / 'fuente'
    fuente.mkdir(parents=True)
    commit = sh(['git', '-C', str(V4), 'rev-parse', 'HEAD'])
    sucio = sh(['git', '-C', str(V4), 'status', '--porcelain'])
    arch = subprocess.run(['git', '-C', str(V4), 'archive', 'HEAD'], check=True, capture_output=True).stdout
    subprocess.run(['tar', '-x', '-C', str(fuente)], input=arch, check=True)
    c = fuente / 'coverability_tree_c'
    cc = os.environ.get('CC') or shutil.which('gcc') or shutil.which('cc')
    sh(['make', '-s', f'CC={cc}'], cwd=c)
    clases = BUILD / 'clases'
    clases.mkdir()
    fuentes_java = sorted(str(p) for p in (fuente / 'src').glob('*.java'))
    sh(['javac', '-nowarn', '-cp', str(fuente / 'lib') + '/*', '-d', str(clases)] + fuentes_java)
    return {'commit_v4': commit, 'v4_con_cambios_sin_commit': bool(sucio),
            'c_binario': str((c / 'coverability_tree').relative_to(AQUI)), 'cc': cc,
            'cc_version': sh([cc, '--version']).splitlines()[0],
            'java_version': subprocess.run(['java', '-version'], capture_output=True, text=True).stderr.splitlines()[0],
            'red': RED, 'red_sha256': sh(['shasum', '-a', '256', str(fuente / RED)]).split()[0]
            if shutil.which('shasum') else sh(['sha256sum', str(fuente / RED)]).split()[0]}


def maquina():
    info = {'fecha': datetime.now().isoformat(timespec='seconds'), 'sistema': platform.platform(),
            'python': platform.python_version(), 'nucleos_logicos': os.cpu_count()}
    if sys.platform == 'darwin':
        q = lambda k: sh(['sysctl', '-n', k])
        info.update(cpu=q('machdep.cpu.brand_string'), nucleos_p=int(q('hw.perflevel0.physicalcpu')),
                    nucleos_e=int(q('hw.perflevel1.physicalcpu')), memoria_gib=int(q('hw.memsize')) / 2**30)
    else:
        try:
            info['cpu'] = next(l.split(':', 1)[1].strip() for l in open('/proc/cpuinfo') if l.startswith('model name'))
        except (OSError, StopIteration):
            info['cpu'] = platform.processor()
        info['memoria_gib'] = os.sysconf('SC_PAGE_SIZE') * os.sysconf('SC_PHYS_PAGES') / 2**30
    return info


def carga():
    uno, cinco, quince = os.getloadavg()
    top = []
    try:
        out = sh(['ps', '-Ao', 'pcpu,comm', '-r'] if sys.platform == 'darwin' else ['ps', '-eo', 'pcpu,comm', '--sort=-pcpu'])
        for l in out.splitlines()[1:6]:
            pc, _, cmd = l.strip().partition(' ')
            top.append({'cpu_pct': float(pc), 'proceso': Path(cmd.strip()).name[:60]})
    except Exception:
        pass
    return {'carga_1m': round(uno, 2), 'carga_5m': round(cinco, 2), 'carga_15m': round(quince, 2), 'procesos': top}


def comando(cfg):
    fuente = BUILD / 'fuente'
    red = str(fuente / RED)
    if cfg['impl'] == 'c':
        return [str(fuente / 'coverability_tree_c/coverability_tree'), red, str(cfg['hilos']), str(LOTE)]
    clase = JAVA_SERIE[cfg['variante']]
    cp = f"{BUILD / 'clases'}{os.pathsep}{fuente / 'lib'}/*"
    args = [red]
    if cfg['variante'] == 'v10':
        args += [str(cfg['hilos']), str(LOTE)]
    elif cfg['variante'] != 'v5':
        args += [str(cfg['hilos'])]
    return ['java', '-cp', cp, clase] + args


def nombre(cfg):
    return f"{cfg['plan']}_{cfg['impl']}_{cfg.get('variante', 'c')}_{cfg['hilos']}h"


def correr_una(cfg, rep):
    cmd = comando(cfg)
    with tempfile.TemporaryDirectory() as tmp:
        t0 = time.perf_counter()
        p = subprocess.run(cmd, cwd=tmp, capture_output=True, text=True, errors='replace', timeout=900)
        wall = (time.perf_counter() - t0) * 1000
    salida = p.stdout + p.stderr
    destino = LOGS / cfg['plan'] / f'{nombre(cfg)}_r{rep:02d}.log'
    destino.parent.mkdir(parents=True, exist_ok=True)
    destino.write_text(f"# {' '.join(cmd)}\n# codigo={p.returncode} wall_ms={wall:.2f}\n{salida}")
    nodos, ms = leer_salida(salida)
    return {'plan': cfg['plan'], 'impl': cfg['impl'], 'variante': cfg.get('variante', 'c'), 'hilos': cfg['hilos'],
            'rep': rep, 'codigo': p.returncode, 'nodos': nodos, 'ms_interno': ms, 'ms_reloj': round(wall, 2),
            'log': str(destino.relative_to(AQUI))}


def leer_salida(salida):
    """Resumen final del programa. v1-v5 también imprimen progreso («[2s] Nodos explorados: …»), que se ignora
    porque no empieza la línea."""
    n = re.findall(r'^Nodos explorados:\s*(\d+)', salida, re.M)
    t = re.findall(r'^Tiempo de ejecución:\s*(\d+)\s*ms', salida, re.M)
    return (int(n[-1]) if n else None), (int(t[-1]) if t else None)


def reparsear():
    """Recalcula nodos y tiempos desde los logs guardados, sin volver a correr."""
    meta = json.loads((AQUI / 'resumen.json').read_text())
    meta.pop('resumen', None)
    with open(AQUI / 'resultados.csv') as f:
        filas = list(csv.DictReader(f))
    for r in filas:
        nodos, ms = leer_salida((AQUI / r['log']).read_text())
        r.update(nodos=nodos, ms_interno=ms, hilos=int(r['hilos']), rep=int(r['rep']), codigo=int(r['codigo']),
                 ms_reloj=float(r['ms_reloj']))
    with open(AQUI / 'resultados.csv', 'w', newline='') as f:
        w = csv.DictWriter(f, fieldnames=list(filas[0].keys()))
        w.writeheader()
        w.writerows(filas)
    res = resumir(filas)
    (AQUI / 'resumen.json').write_text(json.dumps(dict(meta, resumen=res), ensure_ascii=False, indent=1))
    escribir_resumen(meta, res)
    print('Recalculado desde los logs: summary.md, resultados.csv y resumen.json')


def planes(plan):
    cfgs = []
    if plan in ('hilos', 'todo'):
        for h in (1, 2, 4, 8, 10, 16):
            cfgs.append({'plan': 'hilos', 'impl': 'c', 'hilos': h})
            cfgs.append({'plan': 'hilos', 'impl': 'java', 'variante': 'v10', 'hilos': h})
    if plan in ('serie', 'todo'):
        for v in ('v1', 'v2', 'v3', 'v4', 'v5', 'v10'):
            cfgs.append({'plan': 'serie', 'impl': 'java', 'variante': v, 'hilos': 1})
        cfgs.append({'plan': 'serie', 'impl': 'c', 'hilos': 1})
    return cfgs


def resumir(filas):
    grupos = {}
    for f in filas:
        grupos.setdefault((f['plan'], f['impl'], f['variante'], f['hilos']), []).append(f)
    res = []
    for (plan, impl, var, h), fs in grupos.items():
        ok = [f for f in fs if f['codigo'] == 0 and f['nodos'] == NODOS_ESPERADOS and f['ms_interno'] is not None]
        ints = [f['ms_interno'] for f in ok]
        walls = [f['ms_reloj'] for f in ok]
        clave = ('serie', 'c' if impl == 'c' else var) if plan == 'serie' else (impl, h)
        res.append({'plan': plan, 'impl': impl, 'variante': var, 'hilos': h, 'corridas': len(fs), 'validas': len(ok),
                    'interno_mediana': statistics.median(ints) if ints else None,
                    'interno_min': min(ints) if ints else None, 'interno_max': max(ints) if ints else None,
                    'reloj_mediana': round(statistics.median(walls), 1) if walls else None,
                    'cuadro21_ms': CUADRO21.get(clave)})
    return res


def fmt(v, dec=0):
    if v is None:
        return '-'
    s = f'{v:,.{dec}f}'
    return s.replace(',', 'X').replace('.', ',').replace('X', '.')


def escribir_resumen(meta, res):
    L = [f"# Campaña de hilos y serie de optimizaciones de V4 ({meta['maquina']['fecha'][:10]})", '',
         'Red: `net_3_omega.json` (146.930 nodos), lote de 100. Cada corrida es un proceso nuevo y se valida que '
         'explore 146.930 nodos. «Interno» es el tiempo que imprime el programa, la misma métrica del Cuadro 21. '
         '«Reloj» incluye el arranque del proceso (JVM en Java).', '',
         f"Máquina: {meta['maquina'].get('cpu')}, {meta['maquina'].get('nucleos_logicos')} núcleos lógicos"
         + (f" ({meta['maquina']['nucleos_p']} de rendimiento y {meta['maquina']['nucleos_e']} de eficiencia)"
            if 'nucleos_p' in meta['maquina'] else '')
         + f", {fmt(meta['maquina'].get('memoria_gib'))} GiB, {meta['maquina']['sistema']}. "
         f"V4 en el commit `{meta['build']['commit_v4'][:7]}`. {meta['build']['cc_version']}. {meta['build']['java_version']}.",
         '', 'La tesis midió en otra máquina (Apple Silicon de 8 núcleos, Cap. 8). Los valores del Cuadro 21 se muestran '
         'al lado solo como referencia. No se mezclan con estos.', '']
    for plan, titulo in (('hilos', 'Hilos'), ('serie', 'Serie de optimizaciones (1 hilo)')):
        filas = [r for r in res if r['plan'] == plan]
        if not filas:
            continue
        L += [f'## {titulo}', '']
        L += ['| Implementación | Hilos | Válidas | Interno mediana (ms) | Mín–máx (ms) | Aceleración | Reloj mediana (ms) | Cuadro 21 (ms) |',
              '|---|---:|---:|---:|---:|---:|---:|---:|']
        orden = sorted(filas, key=lambda r: (r['impl'], int(r['variante'][1:]) if r['variante'].startswith('v') else 0, r['hilos']))
        for r in orden:
            if plan == 'hilos':
                base = next((x['interno_mediana'] for x in filas if x['impl'] == r['impl'] and x['hilos'] == 1), None)
            else:
                base = next((x['interno_mediana'] for x in filas if x['variante'] == 'v1'), None)
            acel = base / r['interno_mediana'] if base and r['interno_mediana'] else None
            impl = 'V4-C' if r['impl'] == 'c' else f"Java {r['variante']}"
            L.append(f"| {impl} | {r['hilos']} | {r['validas']}/{r['corridas']} | {fmt(r['interno_mediana'])} | "
                     f"{fmt(r['interno_min'])}–{fmt(r['interno_max'])} | {fmt(acel, 2)}× | {fmt(r['reloj_mediana'])} | "
                     f"{fmt(r['cuadro21_ms'])} |")
        L.append('')
        L.append('Aceleración: respecto de 1 hilo de la misma implementación.' if plan == 'hilos'
                 else 'Aceleración: respecto de la mediana de v1 en esta misma campaña.')
        L.append('')
    c = meta['carga']
    L += ['## Condiciones', '',
          f"Carga del sistema al empezar: {c['inicio']['carga_1m']} (1 min), al terminar: {c['fin']['carga_1m']}. "
          'La máquina tenía otras aplicaciones abiertas. Procesos con más CPU al empezar: '
          + ', '.join(f"{p['proceso']} {fmt(p['cpu_pct'])} %" for p in c['inicio']['procesos'][:4]) + '.', '',
          'El orden de las configuraciones se mezcla en cada ronda para que la carga externa afecte a todas por igual. '
          'Los logs de cada corrida están en `logs/` y los datos crudos en `resultados.csv`.', '']
    (AQUI / 'summary.md').write_text('\n'.join(L))


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--plan', choices=('hilos', 'serie', 'todo'), default='todo')
    ap.add_argument('--reps', type=int, default=None, help='repeticiones (por defecto 10 en hilos y 3 en serie)')
    ap.add_argument('--semilla', type=int, default=20261204)
    ap.add_argument('--reparsear', action='store_true', help='recalcular desde logs/ sin correr')
    a = ap.parse_args()
    if a.reparsear:
        return reparsear()
    meta_prev = json.loads((AQUI / 'resumen.json').read_text()) if (AQUI / 'resumen.json').exists() else {}
    print('Compilando V4 desde el repositorio…', flush=True)
    build = compilar()
    meta = {'maquina': maquina(), 'build': build, 'carga': {'inicio': carga()}, 'lote': LOTE}
    filas_prev = []
    if (AQUI / 'resultados.csv').exists():
        with open(AQUI / 'resultados.csv') as f:
            for r in csv.DictReader(f):
                if r['plan'] not in (('hilos', 'serie') if a.plan == 'todo' else (a.plan,)):
                    for k in ('hilos', 'rep', 'codigo'):
                        r[k] = int(r[k])
                    for k in ('nodos', 'ms_interno'):
                        r[k] = int(r[k]) if r[k] else None
                    r['ms_reloj'] = float(r['ms_reloj'])
                    filas_prev.append(r)
    rnd = random.Random(a.semilla)
    filas = []
    for plan_actual in (('hilos', 'serie') if a.plan == 'todo' else (a.plan,)):
        cfgs = planes(plan_actual)
        reps = a.reps or (10 if plan_actual == 'hilos' else 3)
        total = reps * len(cfgs)
        k = 0
        for rep in range(1, reps + 1):
            orden = cfgs[:]
            rnd.shuffle(orden)
            for cfg in orden:
                k += 1
                f = correr_una(cfg, rep)
                filas.append(f)
                print(f"[{k}/{total}] {nombre(cfg)} r{rep}: {f['nodos']} nodos, {f['ms_interno']} ms internos, "
                      f"{f['ms_reloj']:.0f} ms reloj", flush=True)
    meta['carga']['fin'] = carga()
    todas = filas_prev + filas
    with open(AQUI / 'resultados.csv', 'w', newline='') as f:
        w = csv.DictWriter(f, fieldnames=list(filas[0].keys()))
        w.writeheader()
        w.writerows(todas)
    res = resumir(todas)
    if meta_prev and a.plan != 'todo':
        meta.setdefault('corridas_anteriores', meta_prev.get('corridas_anteriores', []) + [
            {k: meta_prev[k] for k in ('maquina', 'build', 'carga') if k in meta_prev}])
    (AQUI / 'resumen.json').write_text(json.dumps(dict(meta, resumen=res), ensure_ascii=False, indent=1))
    escribir_resumen(meta, res)
    print('\nListo: summary.md, resultados.csv, resumen.json y logs/', flush=True)


if __name__ == '__main__':
    main()
