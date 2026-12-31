# Reemplazo del asistente de voz del sistema: sustituir a XiaoBu y XiaoAi por el modelo de lenguaje que elijas con LSPosed

> Con LSPosed, Zafiro puede reemplazar a XiaoBu de ColorOS (Breeno) y a XiaoAi de HyperOS (Súper XiaoAi): tocas como siempre el botón de encendido o invocas por voz al asistente del sistema; las instrucciones del sistema de uso diario las ejecuta al instante el asistente nativo, y solo las preguntas que de verdad necesitan razonamiento inteligente, búsqueda de información o uso de herramientas las responde Zafiro junto con tu modelo BYOK elegido (Claude, Gemini, DeepSeek, OpenAI, etc.), renderizándolas directamente en la interfaz de tarjeta y bloque de pensamiento del asistente nativo.

## Por qué el «desvío según necesidad» es el uso correcto al sustituir un asistente de voz

El asistente del sistema que trae el teléfono tiene dos ventajas naturales: la invocación global es comodísima y está integrado con el sistema subyacente: consultar el tiempo, poner una alarma, encender la linterna, fijar una cuenta atrás, ajustar el brillo o el volumen, llamar o enviar un SMS: el asistente de fábrica lo hace en décimas de segundo, y no hace falta dar toda la vuelta enviándolo a un modelo de lenguaje en la nube.

El verdadero problema está en otra parte: en cuanto preguntas algo un poco más complejo, quieres analizar algo combinándolo con tu propia memoria y tus hábitos, o quieres que llame a las herramientas MCP / Python que tengas conectadas, el asistente de fábrica se queda corto enseguida, y encima no te deja cambiar al modelo que tú quieres usar.

La solución de reemplazo de Zafiro está diseñada precisamente sobre **«las instrucciones sencillas del sistema vuelven al instante al nativo; solo cuando se necesita inteligencia se entregan a Zafiro»**:

- **Escenarios que vuelven al instante al asistente nativo (se les permite pasar mediante las reglas de reemplazo)**:
  - «¿Qué tiempo hará mañana?», «pon una alarma para mañana a las 7», «enciende la linterna», «cuenta atrás de 15 minutos», «llama a XX», «baja el brillo de la pantalla», «navega hasta la oficina»: cuando una instrucción coincide con una regla para el asistente nativo, se deja pasar directamente, conservando por completo la velocidad de respuesta de fábrica y el control a nivel de sistema;
- **Escenarios inteligentes que gestiona Zafiro**:
  - consultas complejas de conocimiento, código o tecnología (las responden Claude, Gemini, DeepSeek u OpenAI, según el que designes, mostrando en streaming el proceso de pensamiento y la respuesta);
  - preguntas que necesitan profundizar en la red, consultar contenido web o combinar la memoria local para un juicio personalizado;
  - de paso, dejar que el agente ejecute un script Python local, se conecte por SSH a consultar el estado de un servidor o llame a las herramientas MCP externas que tengas configuradas.

La experiencia de invocación en sí se mantiene exactamente igual: en la fase de instalación del Hook se preconecta ya el entorno de ejecución del agente en el proceso principal, para reducir la espera de arranque en frío en la primera invocación, y la respuesta y el bloque de pensamiento se renderizan directamente en la ventana flotante nativa del asistente del sistema y en las tarjetas de conversación de varios turnos.

## Asistentes del sistema compatibles actualmente y versiones adaptadas

En el Hook del host, Zafiro usa configuración de versiones orientada a datos y coincidencia con la versión más cercana (`AssistantTakeoverBootstrap`), y actualmente trae incluidos dos conjuntos de asistentes de voz del sistema:

| Asistente de voz del sistema | Nombre de paquete | Sistema correspondiente | Mecanismo de adaptación y versiones de configuración incluidas |
|---|---|---|---|
| **XiaoBu (Breeno)** | `com.heytap.speechassist` | ColorOS | Intercepta la entrada y las instrucciones nativas, suprime las acciones de limpieza y renderiza directamente el estado de pensamiento y la respuesta en la tarjeta de varios turnos nativa `AIChatViewBean`; las configuraciones incluidas cubren `12.8.3`, `12.9.6`, `12.9.9`, `13.3.2`, `13.3.5`, `13.4.3` y `13.5.2` (por coincidencia con la versión más cercana) |
| **XiaoAi / Súper XiaoAi** | `com.miui.voiceassist` | HyperOS | Intercepta el flujo nativo de texto/TTS y las instrucciones fuera de la lista de permitidos, e inyecta directamente la respuesta de texto en streaming en la tarjeta nativa; configuración incluida `507013003` |

## Reglas de reemplazo (Takeover Rules)

En los ajustes de Zafiro puedes configurar libremente reglas de reemplazo por patrón de expresión regular o palabra clave (por ejemplo, fijar un prefijo de activación concreto, o excluir instrucciones del sistema como el tiempo, la alarma o la linterna para que las gestione el asistente predeterminado). Las reglas de reemplazo pertenecen de forma independiente al grupo **Takeover rules** de la [copia de seguridad `.zafiro`](https://github.com/niki914/zafiro/blob/main/docs/android/es/backup-and-restore.md), y al cambiar de teléfono se las puede llevar directamente.

## Requisitos previos y límites

- **Permisos y alcance**: se necesita **Root + LSPosed** y, en el gestor de LSPosed, activar el módulo Zafiro y marcar como alcance `com.heytap.speechassist` (XiaoBu) o `com.miui.voiceassist` (XiaoAi).
- **Aislamiento entre procesos**: la clave de API del modelo, el almacenamiento de conversaciones y el entorno de ejecución del agente se conservan estrictamente en el proceso principal de Zafiro; el proceso host solo transmite mediante Binder el flujo de datos puramente semántico (Thinking, Tools, Content) y no expone el estado interno sensible de la aplicación principal.
- **Degradación segura de comandos peligrosos**: en la interfaz host del asistente de voz, si el agente activa un comando Shell marcado como `CONFIRM` (necesita confirmación humana en un diálogo emergente), como la ruta host no tiene diálogo de confirmación, Zafiro rechaza directamente ese comando y no lo deja pasar en silencio.
- **Riesgo de actualización del host**: XiaoBu y XiaoAi son aplicaciones del sistema de código cerrado; una actualización mayor puede cambiar la estructura interna de clases ofuscadas y hacer que el reemplazo deje temporalmente de funcionar; se recomienda actualizar la aplicación host solo tras confirmar la adaptación a la nueva versión.
- **Posicionamiento principal y secundario**: la interfaz principal de Zafiro y su entorno local de agente son el núcleo; el reemplazo del asistente de voz es una capacidad opcional y ampliable, y desactivarlo no afecta a ninguna otra función.

---

### Demostración

| XiaoBu (ColorOS) | XiaoAi (HyperOS) |
|---|---|
| ![Demostración del reemplazo del asistente de voz del sistema XiaoBu de ColorOS](https://github.com/niki914/zafiro/blob/main/res/takeover/breeno__termux.gif?raw=true) | ![Demostración del reemplazo del asistente de voz del sistema XiaoAi de HyperOS](https://github.com/niki914/zafiro/blob/main/res/takeover/hyper__intro.gif?raw=true) |

---

### Documentación relacionada

- [Por qué Zafiro](https://github.com/niki914/zafiro/blob/main/docs/android/es/why-zafiro.md) — la escalera de permisos completa y el panorama de capacidades
- [Dynamic Hooks: escribir, compilar y depurar módulos Xposed directamente en el teléfono](https://github.com/niki914/zafiro/blob/main/docs/android/es/ai-xposed-dynamic-hooks.md) — capacidad de parche dinámico también basada en LSPosed
- [Seguridad y privacidad](https://github.com/niki914/zafiro/blob/main/docs/android/es/security-and-privacy.md) — los mecanismos de aprobación de comandos Shell y de enmascaramiento
- [Copia de seguridad local y migración a otro teléfono](https://github.com/niki914/zafiro/blob/main/docs/android/es/backup-and-restore.md) — cómo las reglas de reemplazo viajan con la copia de seguridad `.zafiro`
