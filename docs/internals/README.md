# Documentos internos de V4

Esta carpeta agrupa notas, análisis y material de trabajo generados durante el
desarrollo de V4. **No es material canónico para la revisión pública de la
tesis**: la narrativa oficial está en la tesis, los papers y los repositorios
hermanos. Estos archivos se conservan aquí para auditoría, reproducibilidad
y referencia histórica de los revisores que necesiten profundizar en el
proceso de desarrollo.

## Qué hay aquí

| Archivo                          | Origen                                  | Descripción                                                                                                              |
| -------------------------------- | --------------------------------------- | ------------------------------------------------------------------------------------------------------------------------ |
| `ANALISIS_V4.md`                 | Análisis técnico exhaustivo             | Recorrido por la evolución v1→v6, estructura de clases, decisiones de paralelismo, métricas internas.                    |
| `BENCHMARK_VERSIONS.md`          | Tablas de benchmark entre versiones     | Comparación de tiempos entre las variantes Java v1, v2, v3, v4, v5, v6 con diferentes números de hilos.                  |
| `CLAUDE.md`                      | Notas operativas de desarrollo          | Mapeo de archivos clave, instrucciones de compilación/ejecución, advertencias sobre instrumentación y decisiones de API. |
| `COMPARATIVA_TINA_RESULTADOS.md` | Tabla detallada vs TINA                 | Comparación de conteos y tiempos frente a TINA en distintas redes, con notas metodológicas.                              |
| `GUIA_COMPLETA_PRESENTACION.md`  | Notas de defensa                        | Guion para la presentación de la tesis con motivación, evidencia, contraargumentos y cierre.                             |
| `IMPLEMENTATION_SUMMARY.txt`     | Resumen ejecutivo de implementación     | Lista de características, decisiones arquitectónicas y métricas de validación del V4.                                    |
| `NOTE-20251006`                  | Nota fechada                            | Bitácora breve del 6 de octubre de 2025: ajustes, observaciones, pendientes.                                            |
| `ONE_SHOT_PROMPT.md`             | Prompt de reconstrucción                | Plantilla usada para regenerar el V4 desde otra sesión.                                                                  |
| `PARALLELISM_ANALYSIS.md`        | Análisis de paralelismo                 | Por qué el paralelismo por subredes agregó overhead; por qué V4 v10/C pasó a batch parallelism sobre la red completa.    |
| `PERFORMANCE_ANALYSIS.md`        | Análisis de rendimiento                 | Profiling, cuellos de botella, impacto de la instrumentación, comparativa MurmurHash3 vs MD5, parent pointers, batch.   |
| `TABLA_COMPARATIVA_COMPLETA.md`  | Tabla única de comparación              | Resumen consolidado de las 4 versiones del proyecto con métricas y observaciones metodológicas.                          |
| `tina_benchmark_results.md`      | Resultados crudos vs TINA               | Log de una corrida de benchmark contra TINA con notas de análisis.                                                      |

## Cómo se relacionan con el material canónico

- **Tesis** (`https://github.com/juanchula/tesis-latex`): contiene la narrativa argumentativa completa. Las cifras de estos documentos se citan, pero siempre referenciando a la fuente de evidencia cruda.
- **Paper v2/v3** (en el repo de tesis): resumen canónico de la evolución V1→V4 y de la validación externa.
- **README.md** (en el root de este repo): punto de entrada para quien quiera reproducir los benchmarks.

## Política de mantenimiento

Estos archivos se preservan tal como estaban al cierre de cada ciclo de
trabajo. Si una métrica cambió, eso está documentado en el commit que
introdujo el cambio y, cuando aplica, en una nueva entrada en
`docs/evidence/`.
