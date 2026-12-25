# Use OrangTask from ChatGPT, Claude or your phone

[English](#english) | [Español](#español)

Checked on 25 December 2026. OrangTask does not charge for this and runs no AI of its own. The
assistant does the thinking on your own plan.

## English

### What works today

| Way | Plan | On a phone | Tested by us |
| --- | --- | --- | --- |
| ChatGPT, OrangTask from the Plugins directory | [All plans have the directory](https://help.openai.com/en/articles/20001256-plugins-in-chatgpt), each plugin can have its own limits | Yes, also by [voice](https://help.openai.com/en/articles/6825453-chatgpt-release-notes) | Not listed yet, so this does not work today |
| ChatGPT, own server added by hand | Business, Enterprise and Edu. Plus and Pro are unclear, see below | [Web only](https://help.openai.com/en/articles/12584461-connecting-custom-mcp-servers-in-chatgpt) | Only with a test program, not with a ChatGPT account |
| Claude, custom connector | [All plans, one connector on Free](https://support.claude.com/en/articles/11175166-get-started-with-custom-connectors-using-remote-mcp) | [Yes, but add it on the web first](https://support.claude.com/en/articles/11176164-use-connectors-to-extend-claude-s-capabilities) | Only with a test program, not with a Claude account |
| MacroDroid with an API key | Free, with ads and 5 macros | Yes, phone only | The OrangTask side yes, a phone no |

### Connect ChatGPT

OpenAI's pages do not agree about Plus and Pro. The [pricing page](https://chatgpt.com/pricing/) ticks
"Developer mode" for them. The [help page](https://help.openai.com/en/articles/12584461-connecting-custom-mcp-servers-in-chatgpt)
names only Business, Enterprise and Edu. If you do not see the button in step 2, your account does not
have it yet.

1. On a computer open [chatgpt.com/plugins](https://chatgpt.com/plugins).
2. Press plus, then **Add custom MCP server**.
3. Name it OrangTask and paste `https://task.oranges.lt/mcp`. Choose OAuth.
4. Read the warning, accept it and create it.
5. Sign in to OrangTask, read what it may do and press **Allow**.
6. In a chat choose OrangTask with `@`, then ask in your own words.

ChatGPT asks before it changes something. You can [change that per app](https://help.openai.com/en/articles/11487775-apps-in-chatgpt).

### Connect Claude

1. On [claude.ai](https://claude.ai) open Settings, Connectors, **Add custom connector**.
2. Paste `https://task.oranges.lt/mcp` and connect.
3. Sign in to OrangTask and press **Allow**.
4. After that it also works in the Claude app on the phone.

### What you can ask

- See today, this week, overdue, one list, one tag or one priority. Search by words.
- Add one task or up to 50 at once, with notes, subtasks, tags, priority and a colour.
- Set a reminder for an exact minute, and repeats such as the last day of each month.
- Reschedule, move, edit or complete up to 50 tasks at once.
- Change only one date of a repeating task, or that date and all later ones.
- Delete. Several tasks or a whole list need a preview first.
- Use lists, tags and scratchpads.

It cannot attach files, assign people or share lists.
Changing several tasks at once, moving tasks, scratchpads and previews need OrangTask server 3.0.1 or newer.
Colours and changing one date of a repeating task need 3.1.0.

### Privacy

The assistant gets the tasks it asks for, and its company handles them under its own policy.
OpenAI says that on Free, Go, Plus and Pro this data
[can be used for training](https://help.openai.com/en/articles/11487775-apps-in-chatgpt) if
"Improve the model for everyone" is on. Disconnect any time in OrangTask, Settings, Integrations.

### Only a phone: MacroDroid with an API key

Not tested on a phone. We only tested the request that MacroDroid sends.

1. In the OrangTask app open Settings, Integrations and make an API key. Copy it, it is shown once.
2. In [MacroDroid](https://play.google.com/store/apps/details?id=com.arlosoft.macrodroid) add a macro and start it from a home screen shortcut.
3. Add the action [Voice Input](https://wiki.macrodroid.com/wiki/index.php/Action:_Voice_Input), choose your language and save to a variable named `tarea`.
4. Add the action [HTTP Request](https://wiki.macrodroid.com/wiki/index.php/Action:_HTTP_Request):
   - Method `POST`, address `https://task.oranges.lt/api/tasks`
   - Header `Authorization` with the value `Bearer otk_...` (your key)
   - Content type `application/json`
   - Body `{"title":"{v=tarea}"}`
5. Say a task. It lands in the inbox. The answer 201 means it was saved.

Good to know:

- Everything you say becomes the title. "Tomorrow at 9" is not turned into a date.
- A fixed time needs an offset, like `"remind_at":"2027-03-14T09:00:00-03:00"`.
- A double quote in the text breaks the request.
- The key opens your whole account. Never share the macro. You can delete the key in the same screen.

## Español

### Qué funciona hoy

| Forma | Plan | En el teléfono | Probado por nosotros |
| --- | --- | --- | --- |
| ChatGPT, OrangTask desde el directorio de Plugins | [Todos los planes tienen el directorio](https://help.openai.com/en/articles/20001256-plugins-in-chatgpt), cada plugin puede tener sus límites | Sí, también por [voz](https://help.openai.com/en/articles/6825453-chatgpt-release-notes) | Todavía no está publicado, así que hoy no funciona |
| ChatGPT, servidor propio añadido a mano | Business, Enterprise y Edu. Con Plus y Pro no está claro, mira más abajo | [Solo en la web](https://help.openai.com/en/articles/12584461-connecting-custom-mcp-servers-in-chatgpt) | Solo con un programa de prueba, no con una cuenta de ChatGPT |
| Claude, conector personalizado | [Todos los planes, un conector en Free](https://support.claude.com/en/articles/11175166-get-started-with-custom-connectors-using-remote-mcp) | [Sí, pero añádelo primero en la web](https://support.claude.com/en/articles/11176164-use-connectors-to-extend-claude-s-capabilities) | Solo con un programa de prueba, no con una cuenta de Claude |
| MacroDroid con una clave API | Gratis, con anuncios y 5 macros | Sí, solo con el teléfono | La parte de OrangTask sí, un teléfono no |

### Conectar ChatGPT

Las páginas de OpenAI no coinciden sobre Plus y Pro. La [página de precios](https://chatgpt.com/pricing/)
marca "Developer mode" para ellos. La [página de ayuda](https://help.openai.com/en/articles/12584461-connecting-custom-mcp-servers-in-chatgpt)
solo nombra Business, Enterprise y Edu. Si no ves el botón del paso 2, tu cuenta todavía no lo tiene.

1. En un ordenador abre [chatgpt.com/plugins](https://chatgpt.com/plugins).
2. Pulsa el botón más y luego **Add custom MCP server**.
3. Ponle el nombre OrangTask y pega `https://task.oranges.lt/mcp`. Elige OAuth.
4. Lee el aviso, acéptalo y créalo.
5. Inicia sesión en OrangTask, lee lo que podrá hacer y pulsa **Permitir**.
6. En un chat elige OrangTask con `@` y pide lo que quieras con tus palabras.

ChatGPT pregunta antes de cambiar algo. Puedes [cambiarlo para cada app](https://help.openai.com/en/articles/11487775-apps-in-chatgpt).

### Conectar Claude

1. En [claude.ai](https://claude.ai) abre Settings, Connectors, **Add custom connector**.
2. Pega `https://task.oranges.lt/mcp` y conecta.
3. Inicia sesión en OrangTask y pulsa **Permitir**.
4. Después también funciona en la app de Claude del teléfono.

### Ocho frases que puedes decir

1. "¿Qué tengo para hoy y qué está atrasado?"
2. "Pasa todas las tareas atrasadas a mañana."
3. "Recuérdame pagar el alquiler el último día de cada mes a las 9."
4. "Añade leche, pan y pilas a la lista Compras."
5. "Ya llamé al dentista, márcalo como hecho."
6. "Mueve la reunión con Ana al jueves a las 15:30 y avísame media hora antes."
7. "Crea la tarea Preparar el viaje con las subtareas pasaporte, maleta y taxi."
8. "Pon prioridad alta a todo lo que vence esta semana en la lista Trabajo."

Cambiar varias tareas a la vez, mover tareas y los borradores necesitan el servidor OrangTask 3.0.1 o más nuevo.
Los colores y cambiar una sola fecha de una tarea repetida necesitan la 3.1.0.

### Privacidad

El asistente recibe las tareas que pide y su empresa las trata según su propia política. OpenAI dice
que en Free, Go, Plus y Pro estos datos
[pueden usarse para entrenar](https://help.openai.com/en/articles/11487775-apps-in-chatgpt) si está
activado "Improve the model for everyone". Puedes desconectarlo cuando quieras en OrangTask, Ajustes,
Integraciones.

### Solo con el teléfono: MacroDroid con una clave API

No probado en un teléfono. Solo probamos la petición que envía MacroDroid.

1. En la app de OrangTask abre Ajustes, Integraciones y crea una clave API. Cópiala, se muestra una sola vez.
2. En [MacroDroid](https://play.google.com/store/apps/details?id=com.arlosoft.macrodroid) crea una macro que empiece con un acceso directo en la pantalla de inicio.
3. Añade la acción [Voice Input](https://wiki.macrodroid.com/wiki/index.php/Action:_Voice_Input), elige español y guarda el texto en una variable llamada `tarea`.
4. Añade la acción [HTTP Request](https://wiki.macrodroid.com/wiki/index.php/Action:_HTTP_Request):
   - Método `POST`, dirección `https://task.oranges.lt/api/tasks`
   - Cabecera `Authorization` con el valor `Bearer otk_...` (tu clave)
   - Tipo de contenido `application/json`
   - Cuerpo `{"title":"{v=tarea}"}`
5. Di una tarea. Llega a la bandeja de entrada. La respuesta 201 significa que se guardó.

Ten en cuenta:

- Todo lo que dices queda como título. "Mañana a las 9" no se convierte en una fecha.
- Una hora fija necesita la diferencia horaria, por ejemplo `"remind_at":"2027-03-14T09:00:00-03:00"`.
- Unas comillas dobles en el texto rompen la petición.
- La clave abre toda tu cuenta. No compartas nunca la macro. Puedes borrar la clave en la misma pantalla.
