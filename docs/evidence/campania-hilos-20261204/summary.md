# Campaña de hilos y serie de optimizaciones de V4 (2026-12-04)

Red: `net_3_omega.json` (146.930 nodos), lote de 100. Cada corrida es un proceso nuevo y se valida que explore 146.930 nodos. «Interno» es el tiempo que imprime el programa, la misma métrica del Cuadro 21. «Reloj» incluye el arranque del proceso (JVM en Java).

Máquina: Apple M4, 10 núcleos lógicos (4 de rendimiento y 6 de eficiencia), 16 GiB, macOS-27.0.1-arm64-arm-64bit. V4 en el commit `299333b`. Apple clang version 21.0.0 (clang-2100.3.34.2). java version "17.0.14" 2025-01-21 LTS.

La tesis midió en otra máquina (Apple Silicon de 8 núcleos, Cap. 8). Los valores del Cuadro 21 se muestran al lado solo como referencia. No se mezclan con estos.

## Hilos

| Implementación | Hilos | Válidas | Interno mediana (ms) | Mín–máx (ms) | Aceleración | Reloj mediana (ms) | Cuadro 21 (ms) |
|---|---:|---:|---:|---:|---:|---:|---:|
| V4-C | 1 | 10/10 | 1.769 | 1.702–1.991 | 1,00× | 1.821 | 1.249 |
| V4-C | 2 | 10/10 | 842 | 809–1.123 | 2,10× | 899 | - |
| V4-C | 4 | 10/10 | 672 | 650–844 | 2,63× | 728 | 912 |
| V4-C | 8 | 10/10 | 657 | 650–688 | 2,69× | 706 | 857 |
| V4-C | 10 | 10/10 | 648 | 614–723 | 2,73× | 699 | - |
| V4-C | 16 | 10/10 | 773 | 693–1.147 | 2,29× | 832 | - |
| Java v10 | 1 | 10/10 | 2.882 | 2.744–3.157 | 1,00× | 3.046 | 1.849 |
| Java v10 | 2 | 10/10 | 1.723 | 1.452–2.060 | 1,67× | 1.891 | 1.687 |
| Java v10 | 4 | 10/10 | 1.182 | 1.084–1.537 | 2,44× | 1.348 | 1.598 |
| Java v10 | 8 | 10/10 | 1.064 | 1.000–1.418 | 2,71× | 1.209 | 1.549 |
| Java v10 | 10 | 10/10 | 1.109 | 1.035–1.659 | 2,60× | 1.267 | - |
| Java v10 | 16 | 10/10 | 1.126 | 1.037–1.378 | 2,56× | 1.275 | - |

Aceleración: respecto de 1 hilo de la misma implementación.

## Serie de optimizaciones (1 hilo)

| Implementación | Hilos | Válidas | Interno mediana (ms) | Mín–máx (ms) | Aceleración | Reloj mediana (ms) | Cuadro 21 (ms) |
|---|---:|---:|---:|---:|---:|---:|---:|
| V4-C | 1 | 3/3 | 1.657 | 1.646–2.011 | 111,85× | 1.800 | 1.249 |
| Java v1 | 1 | 3/3 | 185.342 | 175.601–192.949 | 1,00× | 185.492 | 178.648 |
| Java v2 | 1 | 3/3 | 193.786 | 176.129–208.841 | 0,96× | 193.945 | 177.788 |
| Java v3 | 1 | 3/3 | 14.106 | 13.791–14.607 | 13,14× | 14.223 | 25.959 |
| Java v4 | 1 | 3/3 | 3.325 | 3.297–3.531 | 55,74× | 3.536 | 5.531 |
| Java v5 | 1 | 3/3 | 2.598 | 2.348–2.622 | 71,34× | 2.731 | 3.441 |
| Java v10 | 1 | 3/3 | 2.630 | 2.616–2.880 | 70,47× | 2.756 | 1.849 |

Aceleración: respecto de la mediana de v1 en esta misma campaña.

## Condiciones

Carga del sistema al empezar: 44.24 (1 min), al terminar: 4.85. La máquina tenía otras aplicaciones abiertas. Procesos con más CPU al empezar: Google Chrome Helper (Aperitif Renderer) 73 %, WindowServer 46 %, SiriSuggestionsBookkeepingService 31 %, Google Chrome 18 %.

El orden de las configuraciones se mezcla en cada ronda para que la carga externa afecte a todas por igual. Los logs de cada corrida están en `logs/` y los datos crudos en `resultados.csv`.
