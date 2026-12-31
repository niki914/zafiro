# CodeMode y gestión del contexto: reducir el consumo de tokens con el sandbox QuickJS y el descubrimiento progresivo

> CodeMode es la arquitectura de ejecución de herramientas que Zafiro trae activada por defecto: incrusta un sandbox de QuickJS en el dispositivo local y pliega y oculta —fuera del esquema de la petición— todas las herramientas MCP, las herramientas Python personalizadas y parte de las herramientas integradas de baja frecuencia, para que el modelo busque las API según demanda con BM25 y encadene varias herramientas en una única ejecución JavaScript asíncrona. Así, manteniendo estable el prefijo de la Prompt Cache, se reducen el tamaño del esquema de herramientas y el coste de las idas y vueltas de varios turnos.

## Por qué un agente tradicional con muchas herramientas es lento y consume muchos tokens

Para quien usa BYOK (su propia clave de API), en cuanto las herramientas crecen, el Function Calling tradicional expone enseguida tres problemas de coste:

1. **El esquema de herramientas infla los tokens de entrada de cada petición**: herramientas integradas + herramientas Python personalizadas + unos pocos servicios MCP externos conectados suman fácilmente entre treinta y cincuenta definiciones. Aunque en este turno solo hagas una pregunta sencilla, cada petición debe enviar al modelo el JSON Schema completo, de miles a decenas de miles de tokens.
2. **La tasa de acierto de la Prompt Cache se interrumpe con frecuencia**: basta con que un servidor MCP se añada o se quite, o que una herramienta personalizada se active o se desactive, para que el array `tools` de la parte superior de la petición cambie y rompa directamente el prefijo de la Prompt Cache del modelo.
3. **El coste de ida y vuelta (round-trip) de las tareas de varios pasos es alto**: consultar una lista → filtrar entradas → llamar a una segunda herramienta → organizar el resultado; en el modo tradicional, cada paso debe reenviar todo el historial al modelo de lenguaje para hacer una inferencia, lo que retrasa la respuesta y mete gran cantidad de ruido intermedio en el contexto.

## Los tres mecanismos de CodeMode

Zafiro activa CodeMode por defecto (en la parte superior de los ajustes de herramientas puedes desactivarlo en cualquier momento y volver al modo directo tradicional), y funciona con tres partes coordinadas:

### 1. Plegado de herramientas (Tool Collapsing) y estabilidad de la Prompt Cache

En tiempo de ejecución (`ToolRegistrySynchronizer`) se asigna a cada herramienta una política de exposición (`Direct` / `Collapsed` / `ModelOnly`):

- Las **herramientas centrales de alta frecuencia** se mantienen en `Direct`, expuestas directamente;
- **todas las herramientas MCP externas** y **todas las herramientas Python personalizadas**, junto con herramientas integradas dedicadas de baja frecuencia (`notify`, `view_image`, `ssh`, `py_meta_tools`, `app_patch`), se ponen todas en `Collapsed`: siguen registradas y son ejecutables en cualquier momento, pero **no entran en el esquema `tools` que se envía al modelo de lenguaje**;
- `codemode` en sí se expone al modelo como punto de entrada único de ejecución.

Por eso, conectes cuantos servicios MCP conectes y crees cuantas herramientas Python personalizadas crees, el prefijo de la petición que se envía al modelo se mantiene estable y la Prompt Cache no se invalida al ampliar las herramientas. Al desactivar el interruptor, todas las herramientas (incluidas las MCP ya en caché) vuelven de inmediato a `Direct`.

### 2. Descubrimiento progresivo de API con BM25 (Progressive Discovery)

Las herramientas plegadas no quedan «ciegas» para el modelo. Dentro del sandbox se monta un motor de descubrimiento progresivo basado en **BM25** (`DiscoveryEngine`): cuando el modelo necesita un tipo de capacidad, consulta en el script, por palabra clave, las herramientas relacionadas y sus declaraciones de tipos simplificadas, y solo consume los tokens de la declaración correspondiente en el turno en que realmente necesita llamarla.

### 3. Llamadas encadenadas y filtrado de datos dentro del sandbox QuickJS

El modelo envía, en una llamada a `codemode`, el cuerpo de una función JavaScript asíncrona, que ejecuta el sandbox **QuickJS** del dispositivo (`quickjs-kt`):

- **Varias herramientas encadenadas en un solo turno**: dentro de un script se llaman varias herramientas en secuencia o combinadas, se hacen bucles y filtrados JSON, y solo se devuelve al modelo el resultado final ya depurado, lo que reduce notablemente los turnos de inferencia innecesarios;
- **Almacenamiento temporal a nivel de sesión (`store` / `load`)**: permite guardar y recuperar datos JSON intermedios entre varias llamadas a `codemode` de una misma conversación, evitando que grandes bloques de datos temporales viajen de un lado a otro por el historial;
- **Truncamiento de salida y exportación a disco**: la salida del sandbox tiene un límite estricto de memoria; los resultados que superan `maxOutputTokens` se truncan automáticamente y se exportan a un archivo local (`tool_output`), para que el resultado de una sola herramienta no sature la ventana de contexto;
- **Aislamiento e interrupción**: la instancia QuickJS lleva límites de memoria, límites de pila de llamadas y un tiempo de espera interrumpible; si el usuario detiene la generación o reinicia la sesión, el sandbox activo se cierra al instante.

## Límite de seguridad: CodeMode no elude permisos ni aprobaciones

Al conectar de vuelta con `ToolRegistry`, CodeMode conserva completo el `AgentTenantContext` de la sesión actual. Cualquier herramienta controlada llamada desde el script del sandbox sigue pasando por la precomprobación normal, las reglas de aprobación de ejecución Shell y la cadena de enmascaramiento de datos sensibles: no se forma ninguna elusión de permisos.

Además, cuando en los ajustes del [servidor MCP](https://github.com/niki914/zafiro/blob/main/docs/android/es/two-way-mcp.md) marcas la exposición externa de `codemode`, la interfaz muestra una advertencia de riesgo clara, porque quien llama desde fuera puede llegar indirectamente, a través de scripts del sandbox, a otras herramientas que no fueron expuestas por separado, y solo surte efecto tras tu confirmación activa.

## Controles complementarios de contexto y de factura

Además de CodeMode, Zafiro trae cuatro mecanismos de ejecución que ahorran dinero y dolores de cabeza directamente:

- **Indicador de ocupación de la ventana de contexto**: la interfaz muestra en tiempo real la ocupación de contexto de la conversación actual y se actualiza automáticamente en los límites de segmento;
- **Compactación manual y automática por umbral (`/compact`)**: al escribir `/compact` puedes compactar de inmediato el historial, o fijar un umbral para que se dispare automáticamente; el resumen compactado se presenta en una tarjeta con separación clara;
- **Protección contra bucles de repetición (Repetition Detection)**: cuando en ejecución se detecta que el modelo ha caído en salida repetida o en un bucle de reintentos inútiles, se interrumpe a tiempo, para evitar que sin vigilancia siga consumiendo el saldo de tu API;
- **Cambio rápido de modelo y de profundidad de razonamiento**: en la página principal puedes cambiar directamente de modelo y de nivel de *Thinking*; en pasos sencillos usas un modelo ligero y en tareas complejas cambias a uno potente.

---

### Documentación relacionada

- [MCP bidireccional](https://github.com/niki914/zafiro/blob/main/docs/android/es/two-way-mcp.md) — cómo el acceso a varios MCP se combina con el plegado de CodeMode
- [Python, Shell, SSH y Skills en el dispositivo](https://github.com/niki914/zafiro/blob/main/docs/android/es/python-shell-ssh-skills.md) — cómo las herramientas Python personalizadas entran en el registro en el mismo turno en que se crean
- [Seguridad y privacidad](https://github.com/niki914/zafiro/blob/main/docs/android/es/security-and-privacy.md) — cómo el enmascaramiento y la aprobación de comandos Shell protegen la ejecución de herramientas
- [Por qué Zafiro](https://github.com/niki914/zafiro/blob/main/docs/android/es/why-zafiro.md) — el posicionamiento general y la escalera de permisos
