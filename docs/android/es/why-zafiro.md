# Por qué Zafiro: un agente de IA para Android, abierto y con BYOK — capacidades y límites de permisos

> Zafiro es un agente de IA abierto, con BYOK (trae tu propia clave de API), para Android 8.0+ (API 26), publicado bajo la licencia MIT. No es una simple app de chat que envuelve un modelo: es un entorno de ejecución en el dispositivo, con prioridad local. Puede operar otras aplicaciones desde una pantalla virtual en segundo plano (ofrece una experiencia parecida a la de Doubao Phone —el teléfono de Doubao con asistente integrado—, pero sin estar atado a un hardware concreto ni a un modelo en la nube cerrado), puede ejecutar Python 3, Shell y SSH en el teléfono, reduce el consumo de tokens en llamadas a múltiples herramientas con CodeMode, admite MCP en ambos sentidos y, con Root + LSPosed / LSPatch / NPatch, puede escribir y depurar módulos Xposed directamente en el dispositivo o reemplazar al asistente de voz del sistema.

## En qué se diferencia de las apps de chat con IA habituales y de los asistentes de fabricante como Doubao Phone

Si buscas un agente de IA en Android, las soluciones habituales se dividen a grandes rasgos en tres categorías: clientes de chat que solo conversan, asistentes de teléfono de fabricante vinculados a un hardware concreto o a un servicio en la nube cerrado (como el asistente de Doubao Phone y los asistentes integrados en cada ROM), y herramientas tradicionales de accesibilidad basadas en scripts fijos escritos a mano. El lugar de Zafiro es una cuarta categoría: **un entorno de ejecución local, agnóstico en cuanto al modelo y con el código completamente abierto, que se ejecuta en tu propio teléfono**:

| Dimensión | App de IA de chat habitual | Doubao Phone y asistentes cerrados de fabricante | Scripts tradicionales de accesibilidad | Zafiro |
|---|---|---|---|---|
| Elección del modelo | Solo conversa o está vinculado a un único servicio | Vinculado al modelo en la nube del propio fabricante | Sin un modelo de lenguaje que tome las decisiones | **BYOK**: OpenAI, Anthropic, Gemini, DeepSeek, OpenRouter y cualquier endpoint compatible (con cabeceras de petición personalizadas) |
| Requisitos de hardware y de sistema | Cualquier Android | Suele estar vinculado a un modelo concreto o a una versión de sistema | Cualquier Android | Cualquier dispositivo con **Android 8.0+ (API 26)** |
| Operar otras apps | No admitido | Limitado por la lista de permitidos del fabricante o por su política en la nube | Requiere escribir coordenadas y reglas fijas | **Phone-Use con doble modo: árbol semántico + captura de pantalla**, con pantalla virtual en segundo plano mediante Shizuku / Sui, sin ocupar el primer plano |
| Código local y extensión de herramientas | Ninguno | Cerrado, rara vez permite extensiones del usuario | Scripts limitados | **Python 3 (Chaquopy)** integrado, Shell, SSH, **CodeMode** con QuickJS, Skills y **MCP bidireccional** |
| Capacidades avanzadas sobre el sistema | Ninguna | Cerradas en el sistema del fabricante | Ninguna | Opcional: Root + **LSPosed / LSPatch / NPatch**: escribir, compilar y depurar Dynamic Hooks (Xposed) en el dispositivo, reemplazar a XiaoBu / XiaoAi |
| Datos y privacidad | Suelen pasar por un tercero intermediario | La ejecución y los datos dependen en gran medida de la nube | Se ejecuta en local | **Base de datos local Room** + enmascaramiento local de datos sensibles antes de enviarlos al modelo + aprobación de comandos Shell + copias de seguridad locales `.zafiro` |
| Licencia de código abierto | En su mayoría cerrado | Cerrado | Cerrado o restringido | **Licencia MIT abierta**, código fuente transparente y compilable por ti mismo |

## La escalera de permisos: qué obtienes sin Root y qué añade Root

Zafiro no exige Root. Los permisos desbloquean las funciones por capas, y solo necesitas activar la capa que realmente vayas a usar:

| Nivel de permiso | Capacidades que desbloquea | Notas |
|---|---|---|
| **Sin permisos especiales** | Conversación BYOK con múltiples modelos, CodeMode, Python 3 local y Py-Meta-Tool, Skills, memoria local, enmascaramiento de datos sensibles, acciones rápidas globales al seleccionar texto, vista previa Web/HTML dentro de la app, renderizado LaTeX, MCP bidireccional, SSH, copias de seguridad locales `.zafiro` | Funciona nada más instalarlo; las preguntas cotidianas, escribir scripts, conectar con tu máquina de desarrollo remota y conectar MCP externos no necesitan ni Root ni Shizuku |
| **Servicio de accesibilidad** | Phone-Use en la pantalla principal, Browser-Use | El agente opera las apps directamente en tu pantalla actual; adecuado para dispositivos sin Shizuku configurado |
| **Shizuku o Sui (sin Root)** | **Phone-Use con pantalla virtual en segundo plano**, Shell con identidad Shizuku | Ejecuta apps en una pantalla virtual independiente; tu pantalla principal sigue libre para ver videos o responder mensajes, sin interferencias |
| **Root + LSPosed / LSPatch / NPatch** | **Dynamic Hooks (escribir módulos Xposed en el teléfono)**, **reemplazo del asistente de voz del sistema (XiaoBu / XiaoAi)**, Shell con identidad Root | Pensado para usuarios de root y de ingeniería inversa; si no lo activas, ninguna otra función se ve afectada |

## Diseño del cliente: interfaz nativa y compatibilidad multilingüe

Zafiro no es un juguete geek con un WebView que ejecuta comandos: su interfaz principal está implementada de forma nativa con Jetpack Compose:

- **Lenguajes de diseño intercambiables**: incluye **Material 3 Expressive**, **Material 3** y el estilo **Apple Liquid Glass** basado en `kyant0:backdrop`; permite aplicar un estilo de tema distinto a zonas concretas de la interfaz y, en dispositivos de gama baja, degrada automáticamente el efecto de difuminado para controlar el uso de memoria gráfica.
- **8 idiomas de interfaz y RTL completo**: admite chino simplificado, chino tradicional, inglés, japonés, español, ruso, árabe y persa; el árabe y el persa tienen ya todo el diseño reflejado (RTL), manteniendo al mismo tiempo los bloques de código y las zonas de registro en lectura de izquierda a derecha (LTR).

## Cuándo te conviene Zafiro y cuándo no

- **Te conviene si**:
  - tienes tu propia clave de API de un modelo (o un endpoint intermediario) y quieres conectar el modelo de verdad a la pantalla, el sistema de archivos, Python, Shell, SSH y MCP de Android;
  - quieres una experiencia como la de Doubao Phone —«que la IA opere apps por mí en segundo plano»—, pero valoras más el código abierto, no depender de un modelo de teléfono concreto y poder cambiar de modelo libremente;
  - usas Root / LSPosed / LSPatch / NPatch y quieres probar el ciclo completo en el que el agente escribe un Hook de Xposed, compila el DEX y lo prueba por sí mismo en una pantalla virtual, o quieres sustituir a XiaoBu / XiaoAi por el modelo que tú elijas;
  - usas Claude Code o Cursor en la computadora y necesitas exponer un teléfono real como periférico operable, con capturas de pantalla y herramientas personalizadas ejecutables, mediante MCP.
- **Quizá no te convenga si**:
  - no quieres configurar una clave de API y solo buscas una app de chat en la nube, gratuita y sin configuración, por suscripción mensual;
  - tu dispositivo usa una versión anterior a Android 8.0 (API 26).

---

### Seguir leyendo

- [Dynamic Hooks: escribir, compilar y depurar módulos Xposed / LSPosed directamente en el teléfono](https://github.com/niki914/zafiro/blob/main/docs/android/es/ai-xposed-dynamic-hooks.md)
- [CodeMode y gestión del contexto: menos consumo de tokens con QuickJS y descubrimiento progresivo](https://github.com/niki914/zafiro/blob/main/docs/android/es/codemode-token-optimization.md)
- [Phone-Use y pantalla virtual en segundo plano: automatización abierta del teléfono en segundo plano, sin Root](https://github.com/niki914/zafiro/blob/main/docs/android/es/virtual-display-phone-use.md)
- [MCP bidireccional: el teléfono se conecta a herramientas externas y a la vez se expone como servidor MCP para agentes de código](https://github.com/niki914/zafiro/blob/main/docs/android/es/two-way-mcp.md)
- [Reemplazo del asistente de voz del sistema: sustituir a XiaoBu y XiaoAi por el modelo de lenguaje que elijas](https://github.com/niki914/zafiro/blob/main/docs/android/es/voice-assistant-takeover.md)
- [Python, Shell, SSH y Skills en el dispositivo](https://github.com/niki914/zafiro/blob/main/docs/android/es/python-shell-ssh-skills.md)
- [Interacción diaria y memoria: acciones rápidas al seleccionar texto, prompts rápidos y ramas de conversación](https://github.com/niki914/zafiro/blob/main/docs/android/es/daily-workflow.md)
- [Seguridad y privacidad: enmascaramiento local antes de enviar al modelo y aprobación de comandos Shell](https://github.com/niki914/zafiro/blob/main/docs/android/es/security-and-privacy.md)
- [Copia de seguridad local y migración a otro teléfono: un único archivo `.zafiro`](https://github.com/niki914/zafiro/blob/main/docs/android/es/backup-and-restore.md)
- [Preguntas frecuentes (FAQ)](https://github.com/niki914/zafiro/blob/main/docs/android/es/faq.md)
