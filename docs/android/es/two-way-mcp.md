# MCP bidireccional: el teléfono se conecta a servicios MCP externos y a la vez se expone como servidor MCP para agentes de código

> Zafiro implementa por completo el MCP bidireccional (Model Context Protocol): por un lado actúa como cliente MCP que se conecta a servicios MCP externos por HTTP/HTTPS y amplía el conjunto de herramientas del agente en el teléfono; por otro, trae integrado su propio servidor MCP Streamable HTTP sin estado (`/mcp`), que puede exponer directamente el control de pantalla del teléfono Android real, las herramientas del sistema y las herramientas Python personalizadas que tengas activadas a agentes de código como Claude Code o Cursor en la computadora.

## Primera dirección: el teléfono como cliente MCP que se conecta a servicios externos

En los ajustes de Zafiro puedes conectar servicios MCP propios o de terceros directamente a la conversación en el teléfono:

- **Acceso HTTP estándar y autenticación personalizada**: añade el nombre del servidor, la dirección `http://` o `https://`, y cabeceras de petición personalizadas opcionales en JSON (por ejemplo, `{ "Authorization": "Bearer xxx" }`);
- **Precarga del descubrimiento e información de estado**: al activar el campo de entrada se precarga automáticamente el descubrimiento de herramientas MCP y el estado —cargando o fallo de conexión— se incorpora claramente al contexto de ejecución, para facilitar la resolución de problemas;
- **Sin inflar tokens junto con CodeMode**: con el [CodeMode](https://github.com/niki914/zafiro/blob/main/docs/android/es/codemode-token-optimization.md) activado por defecto, todas las herramientas que expone un MCP externo se pliegan automáticamente y no se meten en el esquema `tools` de cada petición; solo cuando realmente se necesitan se descubren y llaman según demanda mediante BM25. Incluso montando varios servicios MCP con un gran número de herramientas, la Prompt Cache no se invalida;
- **Combinación típica**: por ejemplo, al escribir un [Dynamic Hook](https://github.com/niki914/zafiro/blob/main/docs/android/es/ai-xposed-dynamic-hooks.md), Zafiro en el teléfono puede conectarse por MCP a [REA](https://github.com/morluto/rea) o al «APK MCP» integrado en MT Manager para averiguar el nombre exacto de la clase y la firma del método de la app destino, y después, en el propio teléfono, escribir Java, compilar el DEX y verificar el resultado en la pantalla virtual.

## Segunda dirección: exponer el teléfono Android real como servidor MCP para el agente de código de la computadora

Zafiro trae integrado un **servidor MCP Streamable HTTP sin estado** basado en Ktor CIO (ruta del endpoint `/mcp`), que convierte el teléfono directamente en un periférico real del entorno de desarrollo de la computadora.

### Cómo se usa concretamente y qué problema resuelve

Al desarrollar apps Android en la computadora con Claude Code, Cursor u otro agente de código compatible con MCP, o al hacer depuración en un teléfono real, el agente normalmente solo puede leer y escribir código local y ejecutar tests unitarios; en cuanto llega a verificar la interfaz real y la interacción, tienes que tomar el teléfono en la mano, operarlo, hacer una captura y pegarla de vuelta en el cuadro de diálogo.

Una vez activado el servidor MCP de Zafiro (mediante red local o reenvío de puerto con `adb forward`):

- **Ciclo cerrado de QA de extremo a extremo en el teléfono real**: el agente de código en la computadora se conecta directamente a `http://<host>:<port>/mcp` y, según necesidad, llama a las herramientas que expongas —toque/entrada en pantalla, captura de pantalla, inicio de aplicaciones, lectura de la lista de aplicaciones, Shell, etc.—, opera él mismo el teléfono real y verifica la interfaz y el flujo de negocio;
- **Las herramientas Python personalizadas también se exponen**: las herramientas Python personalizadas que escribas y actives en Zafiro mediante [Py-Meta-Tool](https://github.com/niki914/zafiro/blob/main/docs/android/es/python-shell-ssh-skills.md) también se pueden marcar para exponerlas al servidor MCP (el servidor precarga dinámicamente, antes de cada petición, las herramientas Python personalizadas activadas) y así conectar tus scripts dedicados del teléfono directamente al flujo del agente de escritorio.

## Diseño de seguridad y límites

Al abrir las capacidades del teléfono como interfaz de red, los límites deben ser claros. Zafiro aplica varias protecciones en el pipeline del servidor:

| Mecanismo de seguridad | Explicación de la implementación |
|---|---|
| **Desactivado por defecto, marcado uno a uno** | El servidor MCP no arranca por defecto; al activarlo marcas tú a mano las herramientas integradas y las herramientas Python personalizadas que se exponen al exterior |
| **Autenticación Bearer Token** | Tras configurar un token, el pipeline de peticiones de Ktor valida en primer lugar `Authorization: Bearer <token>`; si falta o no coincide, devuelve directamente `401 Unauthorized` |
| **Protección DNS Rebinding** | Al vincular la dirección de bucle local `127.0.0.1` (por ejemplo, combinado con `adb forward`), se activa automáticamente `enableDnsRebindingProtection` |
| **Sin elusión de permisos y aprobaciones locales** | Las llamadas disparadas por MCP siguen sujetas al sistema de permisos local de Zafiro y a las [reglas de ejecución Shell y al enmascaramiento de datos sensibles](https://github.com/niki914/zafiro/blob/main/docs/android/es/security-and-privacy.md) |
| **Segunda advertencia de riesgo al exponer `codemode`** | Al intentar exponer hacia fuera la herramienta `codemode` aparece un diálogo de advertencia que avisa de que quien llama desde fuera puede llegar indirectamente, a través de scripts del sandbox, a herramientas locales no expuestas por separado |
| **Las credenciales no entran por defecto en la copia de seguridad** | Las cabeceras personalizadas de los MCP externos y el Bearer Token del servidor MCP local se excluyen por defecto al exportar la [copia de seguridad `.zafiro`](https://github.com/niki914/zafiro/blob/main/docs/android/es/backup-and-restore.md) |

---

### Documentación relacionada

- [CodeMode y gestión del contexto](https://github.com/niki914/zafiro/blob/main/docs/android/es/codemode-token-optimization.md) — cómo el acceso a varios MCP mantiene un bajo consumo de tokens
- [Python, Shell, SSH y Skills en el dispositivo](https://github.com/niki914/zafiro/blob/main/docs/android/es/python-shell-ssh-skills.md) — cómo escribir herramientas Python personalizadas exponibles por MCP
- [Dynamic Hooks: escribir, compilar y depurar módulos Xposed directamente en el teléfono](https://github.com/niki914/zafiro/blob/main/docs/android/es/ai-xposed-dynamic-hooks.md) — completar el ciclo de parche junto con un MCP de descompilación
- [Seguridad y privacidad](https://github.com/niki914/zafiro/blob/main/docs/android/es/security-and-privacy.md) — los mecanismos de enmascaramiento y aprobación de comandos
