# Interacción diaria y memoria: acciones rápidas al seleccionar texto, prompts rápidos, ramas de conversación y vista previa integrada

> Usar un agente de IA con frecuencia en la pantalla pequeña del teléfono: la fricción de la interacción decide si quieres abrirlo cada día. En el flujo de uso diario, Zafiro ofrece acciones rápidas globales al seleccionar texto (Text Actions), prompts rápidos y autocompletado con `/`, conversación por ramas en árbol (Regenerate / Fork / Rewind), memoria local persistente (Memory) y vista previa interactiva Web/HTML dentro de la app con renderizado de fórmulas matemáticas LaTeX.

## Acciones rápidas globales al seleccionar texto (Text Actions)

Al leer documentos, ver errores o recorrer hilos en inglés en el teléfono, ir y venir con «copiar → cambiar de app → pegar → escribir la instrucción» es muy fragmentado.

Zafiro registra acciones en el menú de selección de texto a nivel de sistema de Android: mantienes presionado un fragmento de texto en **cualquier app** para seleccionarlo y, directamente desde el menú del sistema que aparece, eliges la acción rápida que tengas configurada (por ejemplo, «traducir al chino», «explicar este error», «extraer los puntos clave», «buscar el contexto»), y se envía con un toque a Zafiro para procesarlo. Estas acciones rápidas se pueden añadir y quitar libremente según tus escenarios frecuentes.

## Prompts rápidos y autocompletado de comandos `/`

Al escribir `/` en el campo de entrada del chat, aparece al instante una lista de autocompletado que reúne de forma unificada tres tipos de entradas frecuentes:

- **Comandos integrados con barra**: como `/new` (abrir una nueva conversación), `/compact` (compactar manualmente el contexto actual), `/vd` (operaciones relacionadas con la pantalla virtual);
- **Prompts rápidos personalizados (Quick Prompts)**: guarda plantillas largas de uso habitual, listas de revisión o instrucciones fijas como elementos rápidos, y al escribir `/` se rellenan con un toque;
- **Activación rápida de Skills**: se vigila dinámicamente el directorio local de Skills y se invocan directamente con `/` las Skills integradas o de la comunidad ya instaladas.

## Ramas de conversación en árbol: Regenerate, Fork y Rewind

Al colaborar con el agente en tareas de varios pasos, a menudo a mitad de camino descubres que otra forma de preguntar u otro modelo sería mejor. La conversación de Zafiro no es una lista lineal que solo puede seguir añadiendo hacia delante:

- **Ramas de regeneración en árbol (Regenerate Branches)**: regenerar no sobrescribe ni borra directamente la respuesta anterior, sino que la guarda como una rama, y en cualquier momento puedes cambiar a una rama o a otra para comparar resultados;
- **Fork y Rewind**: puedes bifurcar una nueva conversación desde cualquier nodo del historial (Fork), o retroceder directamente a un turno para rehacerlo (Rewind); si la sesión actual tiene activa una [pantalla virtual en segundo plano](https://github.com/niki914/zafiro/blob/main/docs/android/es/virtual-display-phone-use.md), al bifurcar, regenerar o retroceder, la pantalla virtual también se transfiere sin interrupciones.

## Memoria local (Memory) y System Prompt independiente

- **Memoria local entre sesiones**: guarda en la memoria local del dispositivo tu información de dispositivo (por ejemplo, si usas LSPosed o LSPatch/NPatch), tus preferencias habituales y los patrones concretos de interfaz de determinadas apps con las que Phone-Use se ha topado, sin tener que repetirlo cada vez que abres una nueva conversación; el contenido de la memoria es totalmente transparente y visible, y admite edición directa multilínea y borrado;
- **System Prompt independiente**: admite configurar tu propio System Prompt independiente, para ajustar con detalle el estilo de respuesta y los hábitos de trabajo del agente.

## Presentación de contenido enriquecido y seguimiento en segundo plano

- **Vista previa Web / HTML dentro de la app**: cuando el agente te genera una página HTML interactiva, una pequeña herramienta de gráficos o te devuelve un enlace web, puedes abrirlo e interactuar directamente en el visor integrado de la app, sin saltar al navegador externo;
- **Renderizado de fórmulas matemáticas LaTeX**: las fórmulas de preguntas técnicas, de algoritmos y académicas se componen y renderizan de forma nativa, y ya no se muestra un montón de código LaTeX sin renderizar;
- **Visualización estructurada de la salida de herramientas**: los datos JSON devueltos por las herramientas se pueden formatear de forma legible y desplegar para ver el detalle, lo que facilita a los usuarios avanzados depurar los parámetros de entrada y los resultados devueltos por las herramientas;
- **Burbuja flotante y notificación permanente en segundo plano**: cuando el agente ejecuta tareas largas en segundo plano, mediante la burbuja flotante y el progreso en la barra de notificaciones sigues el estado en tiempo real, sin ocupar la app actual en primer plano.

---

### Documentación relacionada

- [Por qué Zafiro](https://github.com/niki914/zafiro/blob/main/docs/android/es/why-zafiro.md) — Material 3 Expressive, Apple Liquid Glass y los 8 idiomas de interfaz
- [CodeMode y gestión del contexto](https://github.com/niki914/zafiro/blob/main/docs/android/es/codemode-token-optimization.md) — la compactación de contexto `/compact` y el cambio de profundidad de razonamiento
- [Phone-Use y pantalla virtual en segundo plano](https://github.com/niki914/zafiro/blob/main/docs/android/es/virtual-display-phone-use.md) — la transferencia de la pantalla virtual en las operaciones de bifurcación y la interacción con la ventana flotante
- [Copia de seguridad local y migración a otro teléfono](https://github.com/niki914/zafiro/blob/main/docs/android/es/backup-and-restore.md) — cómo migrar al nuevo teléfono acciones rápidas, prompts, conversaciones y memoria en un solo paquete
