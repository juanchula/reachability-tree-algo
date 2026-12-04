# Campaña de hilos y serie de optimizaciones (4 de diciembre de 2026)

Copia de la evidencia que vive en el repositorio de la tesis (`overleaf/docs/evidence/campania-hilos-20261204`). Se
hizo después de entregar el informe para responder dos preguntas del tribunal posibles: cuánto aportan los hilos si
se repite la medición con varias corridas y si el código de octubre de 2025 (Cuadro 21) rinde distinto del actual.

- [`summary.md`](summary.md): resultados (mediana de 10 corridas por configuración de hilos y 3 por variante de la serie).
- [`commits/README.md`](commits/README.md): commit `d7c0afd` (octubre de 2025) frente al actual.
- `resultados.csv`, `resumen.json` y `logs/`: datos crudos y salida de cada corrida.
- `scripts/correr.py`: el script que la generó. Compila V4 con `git archive HEAD` y corre cada configuración
  como proceso nuevo, en orden mezclado.

Máquina: Apple M4 de 10 núcleos, 16 GiB, macOS 27. La tesis midió en otra máquina, así que estas cifras no se mezclan
con las del Cuadro 21.
