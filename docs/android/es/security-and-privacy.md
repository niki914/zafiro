# Seguridad y privacidad: enmascaramiento local de datos sensibles antes de enviar al modelo y aprobación de comandos Shell

> Zafiro adopta una arquitectura local primero: las conversaciones y la configuración se almacenan por defecto en la base de datos Room local del dispositivo y en el sandbox, sin obligar a vincular una cuenta en la nube. En las dos superficies de riesgo, los datos y la ejecución, Zafiro ofrece respectivamente el «enmascaramiento local de datos sensibles antes de enviarlos a la API del modelo de lenguaje» y una «política configurable de aprobación de comandos Shell en cuatro modos», para garantizar que al entregar el permiso real de herramientas al agente los límites sean claros y controlables.

## I. Enmascaramiento local de datos sensibles antes de enviar al modelo

En modo BYOK, una de las mayores preocupaciones de privacidad es, al pegar registros, ejecutar Shell o leer archivos de configuración, enviar sin querer una clave de API, un token, un número de teléfono o una dirección de red interna al proveedor del modelo de lenguaje.

Antes de que cada petición se serialice y se envíe a la API del modelo, Zafiro ejecuta en el dispositivo local un escaneo de enmascaramiento sobre todo el historial que se va a enviar (`MaskingHook` / `SessionMasker`):

- **Cubre toda la superficie de texto saliente**: no solo escanea tus entradas de usuario, sino que cubre también el texto del historial del asistente, los parámetros de llamada a herramientas (`ToolCall`) y la salida de éxito y de fallo devuelta por las herramientas (`ToolResult`);
- **Marcadores estables por sesión**: las cadenas sensibles detectadas se sustituyen por marcadores con marca de tipo y número de serie (el mismo texto sensible original se asigna al mismo marcador dentro de una misma sesión, y el modelo sigue pudiendo entender las relaciones de referencia entre antes y después), mientras que el contenido original de la conversación almacenado en el teléfono local no se daña;
- **Reglas integradas + reglas personalizadas**: por defecto se activa la regla integrada `API_KEY` (detecta automáticamente `sk-[a-zA-Z0-9_-]{20,}`), y puedes añadir en cualquier momento reglas literales o de expresión regular arbitrarias para bloquear información sensible como números de teléfono, correos, dominios privados o prefijos de tokens personales.

## II. Política de ejecución Shell e interceptación de comandos peligrosos

Como la herramienta Shell de Zafiro admite tres identidades —usuario normal (user), Shizuku y Root— hay que evitar que el modelo juzgue mal y ejecute comandos destructivos. Zafiro ofrece **reglas de ejecución (Execution Rules)** personalizables, y cada regla se puede poner en cuatro modos de ejecución:

| Modo | Comportamiento |
|---|---|
| `CONFIRM` | Pausa la ejecución del comando y muestra un diálogo emergente para pedir confirmación humana; si tocas Rechazar, el turno actual se termina al instante; si la ruta host actual no tiene interfaz de confirmación (por ejemplo, el [reemplazo del asistente de voz del sistema](https://github.com/niki914/zafiro/blob/main/docs/android/es/voice-assistant-takeover.md)), rechaza directamente y de forma segura, sin ejecutar en silencio |
| `ALWAYS` | Al detectarse, intercepta sin condiciones y prohíbe por completo al modelo ejecutar este tipo de comandos |
| `LOCKED_ONLY` | Solo intercepta cuando el teléfono está bloqueado; pensado especialmente para evitar operaciones erróneas de tareas en segundo plano sin vigilancia |
| `DISABLED` | Desactiva temporalmente esa regla |

**Reglas integradas por defecto de protección ante peligros** (activas de fábrica en modo `CONFIRM`) que cubren los siguientes patrones de comando de alto riesgo:

- `rm -rf` (incluidas las variantes con `-r` y `-f` por separado y las combinaciones largas `--recursive --force`)
- `mkfs`, `dd`
- `pm uninstall`, `cmd package uninstall`
- `su`, `setprop`, `reboot`

## III. Límites explícitos de las capacidades de alto privilegio y protección de autorización

Además del enmascaramiento y las reglas Shell, Zafiro también hace un aislamiento explícito en varias entradas clave de alto privilegio:

- **Confirmación en la primera operación de alto privilegio**: antes de activar por primera vez [Phone-Use](https://github.com/niki914/zafiro/blob/main/docs/android/es/virtual-display-phone-use.md) y de crear por primera vez un paquete de [Dynamic Hooks](https://github.com/niki914/zafiro/blob/main/docs/android/es/ai-xposed-dynamic-hooks.md), en ambos casos se requiere un consentimiento explícito y único del usuario;
- **Exclusión estricta de procesos del sistema**: los Dynamic Hooks nunca se cargan en procesos del sistema con `uid < 10000`, y traen integrado un disyuntor de excepciones en los callbacks;
- **CodeMode no elude la aprobación**: cualquier herramienta llamada a través del sandbox QuickJS de [CodeMode](https://github.com/niki914/zafiro/blob/main/docs/android/es/codemode-token-optimization.md) hereda por completo los permisos y el contexto de aprobación de comandos de la sesión actual;
- **Autenticación de red y protección del servidor MCP**: al activar el [servidor MCP](https://github.com/niki914/zafiro/blob/main/docs/android/es/two-way-mcp.md) local se admite la verificación con Bearer Token, al vincular `127.0.0.1` se activa automáticamente la protección DNS Rebinding, y antes de exponer al exterior `codemode` aparece una advertencia explícita de riesgo;
- **La copia de seguridad excluye los secretos por defecto**: al exportar la [copia de seguridad `.zafiro`](https://github.com/niki914/zafiro/blob/main/docs/android/es/backup-and-restore.md), la clave de API del modelo, las cabeceras personalizadas de petición y las credenciales MCP se excluyen por defecto, para evitar que el archivo de la copia de seguridad se difunda y provoque filtraciones de secretos.

---

### Documentación relacionada

- [Copia de seguridad local y migración a otro teléfono](https://github.com/niki914/zafiro/blob/main/docs/android/es/backup-and-restore.md) — el mecanismo de eliminación de secretos de la copia de seguridad `.zafiro` y sus 8 grupos
- [MCP bidireccional](https://github.com/niki914/zafiro/blob/main/docs/android/es/two-way-mcp.md) — la autenticación del servidor MCP y el control de la superficie expuesta
- [Dynamic Hooks: escribir, compilar y depurar módulos Xposed directamente en el teléfono](https://github.com/niki914/zafiro/blob/main/docs/android/es/ai-xposed-dynamic-hooks.md) — la exclusión de procesos del sistema y el mecanismo del disyuntor
- [Por qué Zafiro](https://github.com/niki914/zafiro/blob/main/docs/android/es/why-zafiro.md) — la escalera de permisos completa
