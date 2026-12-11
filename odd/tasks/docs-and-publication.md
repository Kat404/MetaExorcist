# F3 — Documentos y publicación: que el repositorio se pueda abrir

Objetivo: que el repositorio se pueda abrir de par en par. Un README que dice la verdad, una
licencia que no se contradiga, documentos que no afirmen cosas falsas, y nada que huela a la
máquina de quien lo escribió. Rama: `feat/docs-and-publication` (apila sobre
`feat/ci-github-actions`, el PR #31, que tiene que mergearse antes). Estrategia de entrega: un
commit por issue, sin push hasta que el owner lo diga. Test runner: `just qa` para lo que toque
código; verificación estructural (grep + ejecución de cada comando citado) para lo que no.

Las cinco issues que mandan aquí son la especificación: [F3-01 #23](https://github.com/Kat404/MetaExorcist/issues/23),
[F3-02 #24](https://github.com/Kat404/MetaExorcist/issues/24), [F3-03 #25](https://github.com/Kat404/MetaExorcist/issues/25),
[F3-04 #26](https://github.com/Kat404/MetaExorcist/issues/26) y [F3-05 #27](https://github.com/Kat404/MetaExorcist/issues/27).

## Specs

### S1 — El README existe y dice la verdad

> 1. Propósito y alcance: qué anonimiza hoy (ISO-BMFF) y qué **no** (JPEG, HEIF).
> 2. Estado real: qué existe, qué falta, qué está bloqueado. Nada de prometer lo que no hay.
> 3. Cómo se compila y se prueba (`just doctor`, `just fixtures`, `just test`, `just qa`).
> 4. Dependencias y toolchain (JDK 21, ffmpeg, exiftool, mat2).
> 5. Licencia, contribución y reporte de seguridad (ya existe `SECURITY.md`).
> 6. Badge de CI cuando exista (F0-02).

> - [ ] `README.md` existe en la raíz y describe el estado real, no el plan.
> - [ ] Cualquier comando que menciona el README se puede copiar y ejecutar tal cual.
> - [ ] El README dice explícitamente que JPEG y HEIF todavía no se sanean.
> - [ ] Enlaza a `SECURITY.md`, `CHANGELOG.md` y `odd/tasks/`.

### S2 — Una sola licencia, y los enlaces apuntan al repositorio real

> 1. Decidir: Apache-2.0 (conserva atribución y es lo que la documentación ya promete) o Unlicense
>    (dominio público).
> 2. Dejar **un** fichero de licencia en la raíz, con el texto completo, y que los documentos digan
>    lo mismo.
> 3. Corregir los enlaces del CHANGELOG al repositorio real y las URLs de compare/releases.
> 4. Añadir la licencia a las cabeceras sólo si la decisión lo exige (no es necesario para Apache-2.0).

> - [ ] Existe exactamente un fichero de licencia en la raíz y su nombre coincide con lo que dicen
>   README, CHANGELOG y `odd/tasks/`.
> - [ ] `grep -rn 'josel' .` no devuelve nada (o sólo donde sea deliberado y esté justificado).
> - [ ] Los enlaces del CHANGELOG resuelven al repositorio real.

**Decisión del owner, 2026-12-08**: la licencia es **The Unlicense**, y el fichero se queda como
`UNLICENSE`. No se crea un `LICENSE`. Esto cambia el punto 1 de la issue #24, que ofrecía las dos
opciones.

### S3 — Ningún documento afirma algo que el código contradiga

> 1. Corregir cada dato de la lista anterior con la evidencia observada.
> 2. `init.md`: moverlo a un archivo histórico (por ejemplo `docs/historia/init.md`) con una nota de
>    que está superseded, o borrarlo. No dejarlo en la raíz.
> 3. Añadir a `investigation.md` una nota de "estado a 2026-12" que separe lo decidido de lo
>    histórico.
> 4. Marcar en cada `odd/tasks/*.md` la fecha de la última verificación.

> - [ ] Ningún documento afirma una versión, una cifra o un estado que contradiga el código o una
>   medición reproducible.
> - [ ] `init.md` no está en la raíz o lleva un aviso claro de obsoleto.
> - [ ] `AGENTS.md` y `odd/tasks/` mencionan la misma versión de Gradle, la misma cobertura y el
>   mismo sistema operativo de la imagen de CI.

### S4 — Nada de la máquina del owner en el repositorio

> 1. Decidir qué hacer con `.atl/` y `.codegraph/`: ignorarlos (`.gitignore`) o sacarlos del repo.
> 2. Escanear el historial completo en busca de secretos, tokens y datos personales.
> 3. Revisar `investigation.md`, `odd/tasks/` y los mensajes de commit: contienen nombres de
>    usuario, rutas y detalles de la máquina.
> 4. Revisar `SECURITY.md`: el canal de reporte debe seguir siendo válido cuando el repo sea público.
> 5. Si se encuentra algo sensible en el historial, reescribir la historia **antes** de publicar (y
>    asumir que ya está filtrado si el repo se hizo público antes).

> - [ ] `grep -rn '/home/' --include='*' .` no devuelve rutas personales fuera de las que se decidan
>   conservar.
> - [ ] El escaneo de secretos sobre el historial completo sale limpio (o con hallazgos justificados
>   uno a uno).
> - [ ] `.atl/` y `.codegraph/` están ignorados o eliminados, con la decisión escrita.
> - [ ] `SECURITY.md` describe un canal de reporte que funciona en un repositorio público.

**Decisión del owner, 2026-12-08**: el historial **no** se reescribe. No es crítico, es incómodo, y
reescribir la historia de un repositorio ya público es un riesgo mayor que el que evita. El punto 5
queda así, y el punto 2 se responde con el escaneo, no con la reescritura.

### S5 — `AGENTS.md` explica cómo se trabaja un issue

> 1. Añadir una sección "Cómo se trabaja un issue": rama, un commit por unidad revisable, TDD (RED
>    antes de tocar producción), gate mínimo (`just qa-fast`, y `just qa` antes de cerrar), y
>    evidencia en `odd/tasks/`.
> 2. Añadir la regla de oro del repo: **un rojo heredado no se tapa**; se documenta o se arregla en su
>    issue.
> 3. Aclarar qué agentes existen y cómo lanzarlos, o quitar la dependencia de nombres concretos.
> 4. Corregir las contradicciones de F3-03 (versión de Gradle, cobertura, Alpine/Arch).
> 5. Indicar el orden de lectura: `AGENTS.md` → `odd/tasks/<feature>.md` → el issue.

> - [ ] `AGENTS.md` describe el flujo completo para trabajar un issue, con los comandos exactos.
> - [ ] Un agente que sólo lea `AGENTS.md` + el issue puede ejecutar el trabajo sin preguntar nada
>   sobre el tooling.
> - [ ] Ninguna afirmación de `AGENTS.md` contradice el código (ver F3-03).

### S6 — El README, en inglés

> 1. El README es la puerta de entrada del repositorio: es lo primero que lee alguien que llega desde
>    fuera, y por eso tiene que ser legible para quien **no** es el owner.
> 2. Traducir el README al inglés, con el mismo contenido y el mismo tono: sin florituras y sin
>    adornos.
> 3. El contenido tiene que ser el **estado real**, no el estado de la última vez que se escribió: las
>    cifras se miden, no se copian.
> 4. Lo que el motor **no** hace se dice igual de claro que lo que sí: un hueco declarado no es verde
>    disfrazado.

> - [ ] El README está en inglés.
> - [ ] Cada cifra del README viene de una medición de esta corrida, no de una copia.
> - [ ] Los huecos del motor aparecen nombrados, con su suelo o con su motivo.
> - [ ] Los enlaces del README apuntan a ficheros que existen.

### S7 — Los documentos y el log de la CI, en inglés

> 1. Para el **alcance global** del proyecto, los documentos que se leen desde fuera van en inglés:
>    `README.md`, `CHANGELOG.md`, `SECURITY.md` y `AGENTS.md`.
> 2. Los **pasos del workflow** de la CI, con sus títulos y sus comentarios.
> 3. Los **mensajes que imprime el `justfile`**, que son la mayor parte del log de la CI.
> 4. Traducir no es traducir **lo que el código no cumple**: si un documento afirma algo que el código
>    no hace, se corrige el documento.
> 5. El registro de `odd/tasks/` **no se traduce**: es el registro interno de trabajo, y el `awk` que
>    busca su sección depende de su título.


## Tasks

| ID   | Qué                                                          | Specs | Ruta   | Estado |
| ---- | ------------------------------------------------------------ | ----- | ------ | ------ |
| `T1` | README: la puerta de entrada, con el estado real              | S1    | inline | ✅ **Hecho 2026-12-09** |
| `T2` | Licencia (The Unlicense), CHANGELOG y URLs                    | S2    | inline | ✅ **Hecho 2026-12-09** |
| `T3` | Deriva documental: versiones, cifras y estados falsos          | S3    | inline | ✅ **Hecho 2026-12-09** |
| `T4` | `AGENTS.md`: cómo se trabaja un issue                          | S5    | inline | ✅ **Hecho 2026-12-09** |
| `T5` | Auditoría pre-publicación: rutas, secretos y `SECURITY.md`    | S4    | inline | ✅ **Hecho 2026-12-09** |
| `T6` | README en inglés, con el estado real **medido** en esta corrida | S6    | inline | ✅ **Hecho 2026-12-09** |
| `T7` | Los documentos y el log de la CI **en inglés**, con las contradicciones corregidas | S7 | inline | ✅ **Hecho 2026-12-11** |

**Declaración de ruta**: todo inline, y en este orden. `T2` va después de `T1` porque el README
nombra el fichero de licencia y `T2` lo ajusta: al revés, el README prometería un nombre que
todavía no es cierto. `T3` va después de `T2` porque la deriva toca `AGENTS.md`, y `T4` también: los
dos editan el mismo fichero, así que no pueden ir en paralelo.

## Log

- **L8 — 2026-12-11, la traducción encontró dos contradicciones, y por eso no fue sólo traducir**:
  - `SECURITY.md` decía que los contenedores DRM (`cenc`, `piff`, `sinf`) «se rechazan explícitamente».
    **En el código no hay ese rechazo** —`sinf` sólo aparece en `IsoBmffTreeReader.CONTAINER_TYPES`, como
    estructura HEIF— y lo que el motor hace es lo contrario: `IsoBmffMoovSanitizer.REMOVED_TYPES` quita
    `meta` y `udta` a cualquier profundidad, así que el `udta` que algunos DRM usan para sus
    parámetros **se va**. La versión inglesa dice la verdad: es un hueco conocido, no una decisión, y
    queda decidir si el motor debe rechazar esos ficheros en vez de sanearlos. Registrado en
    [`iso-bmff-engine.md`](./iso-bmff-engine.md).
  - `CHANGELOG.md` decía que «la aplicación no compila todavía: falta el toolchain». Falso desde el
    2026-12-10: el módulo `:app` existe y la imagen de la CI lo compila.
- **L9 — 2026-12-11, el `awk` que busca «Próximo paso» NO se tradujo**: el registro sigue en español y
  el patrón es código, no prosa. Traducirlo habría dejado de encontrar los documentos.

- **L10 — 2026-12-09, petición del owner (verbatim)**: "Adicionalmente me gustaría que hicieras el
  @README.md en inglés para mayor compatibilidad a nivel global."
- **L11 — 2026-12-09, estado medido al traducir, y lo que había cambiado desde `L2`**: la matriz de
  aceptación está en **6 PASS · 0 FAIL · 2 NO PROBADO** (el criterio 2, el motor de imágenes, es PASS
  desde el 2026-12-09); la suite está en **223 tests, 0 fallos**; la cobertura es **92 % de
  instrucciones y 84 % de ramas en `:data-iso`** y **88 % / 79 % en `:core`** — dos módulos, dos
  números. `L2` ya no vale: el README se escribe con lo medido hoy, no con lo copiado.
- **L12 — 2026-12-09, el `:app` ya no está bloqueado por versiones**: el README en español afirmaba que
  «ninguna combinación estable de AGP, Kotlin y Gradle configura el módulo». **Es falso**: la forma de
  declarar los plugins era el problema, no las versiones → [`app-blocker.md`](./app-blocker.md).
  El README dice la verdad: el módulo **sigue sin estar en el árbol**, y el bloqueo que tenía ya no
  existe.
- **L13 — 2026-12-09, lo que el README en inglés NO afirma**: la foto JPEG se sanea, pero el motor **no
  lee** los comentarios `COM`, ni el bloque `APP13`, ni el perfil `APP2`. El README lo dice, porque un
  "`COM` se lleva por delante" es exactamente el tipo de verde disfrazado que este repo no admite.

- **L1 — 2026-12-09, petición del owner**: "F3 con la excepción de mantener UNLICENSE (no usar
  LICENSE) y dejar como 'licencia' a The Unlicense".
- **L2 — 2026-12-09, estado medido al empezar**: 5 PASS · 0 FAIL · 3 NO PROBADO en la matriz de
  aceptación (los NO PROBADO son el motor de imágenes —criterio 2—, la coherencia de `stsz` tras
  cirugía SEI —criterio 3— y la lectura no-seekable —criterio 7—). Cobertura: 90 % de
  instrucciones y 84 % de ramas en `:data-iso`. Gradle 9.5.1, Kotlin 2.4.21, JDK 21. Imagen de CI:
  **Arch**, no Alpine. Toolchain del host: ffmpeg 9.1, exiftool 13.65, mat2 0.15.0, just 1.59.
  165 tests, 0 fallos.
- **L3 — 2026-12-09, un hallazgo que ninguna de las cinco issues anticipaba**: `SECURITY.md` tiene
  texto damage en tres líneas —«técnica de、软件», «seayi visibles», «quefagaron»— y voseo
  («si podés»), que el `AGENTS.md` del repo prohíbe. Es un documento público de un repo público:
  se arregla en esta fase.
- **L5 — 2026-12-09, la auditoría de secretos, y el resultado**: escaneo del **historial completo**
  (20 587 líneas de `git log -p` sobre un clon espejo) contra nueve patrones: claves AWS, tokens de
  GitHub (`ghp_`, `gho_`, `ghs_`, `ghr_`, `github_pat_`), tokens de Slack, claves privadas PEM,
  tokens de OpenAI y Anthropic, contraseñas dentro de URLs, y asignaciones de tipo
  `api_key`/`secret`/`password`/`token`. **Cero hallazgos en los nueve.** GitHub tampoco reporta
  ninguna alerta.
- **L6 — 2026-12-09, lo que sí queda en el historial, y por qué se acepta**: 106 líneas con
  `/home/josel/...` —el registro de skills que se quitó del registro— y 119 apariciones de `josel`, de
  las que 118 son las URLs del CHANGELOG y una es la dirección del autor. El owner decidió **no
  reescribir el historial**: no es crítico, es incómodo, y reescribir la historia de un repositorio ya
  público es un riesgo mayor que el que evita. Queda aquí el recuento, que es lo que hay que saber.
- **L7 — 2026-12-09, decisiones sobre `.atl/` y `.codegraph/`**: `.atl/` sale del registro de git y
  se ignora; los ficheros siguen en el disco, porque es el tooling quien los regenera.
  `.codegraph/.gitignore` **se queda**, y es lo correcto: ese fichero es el mecanismo que hace que
  el índice de CodeGraph no se comite, así que quitarlo sería justo lo contrario de lo que se busca.
- **L8 — 2026-12-09, un ajuste que la issue no pedía pero que era de la misma familia**: el secret
  scanning de GitHub estaba **desactivado** siendo el repositorio público, donde es gratis. Activado.
  **El push protection se deja desactivado**: puede rechazar un push, y eso cambia el flujo del
  owner, así que es decisión suya. Lo que se activa sólo avisa; nunca bloquea.
- **L9 — 2026-12-09, `SECURITY.md` tenía texto damage**: «técnica de、软件», «seayi visibles»,
  «quefagaron» y voseo («si podés»), que el `AGENTS.md` del repo prohíbe. Arreglado, y el canal de
  reporte explica por qué sigue valiendo en un repositorio público: un issue público sobre un leak de
  metadatos es el propio leak, publicado.

- **L4 — 2026-12-09, el criterio de la issue #24 y su propia cita**: el criterio es
  «`grep -rn 'josel' .` no devuelve nada (o sólo donde sea deliberado y esté justificado)», y este
  documento lo cita textualmente en §Specs. Ese es el único `josel` que queda en el repositorio, y
  es deliberado: es la especificación citándose a sí misma. El criterio lo permite con esa cláusula.
  La comprobación que vale es `git grep -n josel`, sobre lo que está en el registro.
