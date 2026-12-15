# SmartGlasses AI — Prototipo 1

## Funciones
- Micrófono por pulsación y respuestas con Gemini 2.5 Flash.
- Selector de voz + texto o solo texto.
- Traducción con Gemini a inglés, español o francés.
- Comando «revisa mis mensajes nuevos»: muestra notificaciones capturadas desde que Android activa el servicio; no lee el historial completo de WhatsApp.
- Vista previa del texto para las gafas en el teléfono.
- Consulta de dispositivos Bluetooth ya vinculados; NO transmite aún a gafas reales.

## Novedades (diciembre 2026)

La app ahora tiene dos apartados, en la barra de abajo:

### 1. Asistente (con ajustes)
- **Voz + texto / Solo texto**: se cambia con un toque. Si pasas a Solo texto mientras habla, la voz se corta al instante y el texto se sigue mostrando.
- **Tema**: Sistema, Claro, Oscuro o Negro (AMOLED). **Color de la app**: turquesa, azul, morado, naranja o rosa.
- **Respuestas rápidas**: respuestas cortas y directas. Además, todas las respuestas llegan por partes (*streaming*): el texto aparece y se empieza a leer en voz alta sin esperar a que Gemini termine.
- Mientras hablas se ve lo que el micrófono va entendiendo.
- Los ajustes se guardan en el celular.

### 2. Vista gafas
- Abre la cámara trasera y muestra encima el texto como se vería en unas gafas con pantalla (texto brillante y semitransparente).
- Puedes preguntar desde ahí, y cambiar el tamaño, la posición y el color del texto.

Archivos nuevos: `AppSettings.kt`, `GeminiAssistant.kt`, `SmartGlassesApp.kt`, `GlassesViewScreen.kt`. Dependencias nuevas: CameraX 1.5.1. Permiso nuevo: cámara.

## Even (diciembre 2026)

El asistente ahora se llama **Even** y usa la voz del celular en todo.

- **Conversar con Even**: después de cada respuesta vuelve a escucharte. Es calmado: solo habla cuando le hablas, ignora ruidos y muletillas, no pregunta "¿qué necesitas?" y, si te quedas callado unos segundos, la conversación se pausa sola. Para terminar: «gracias Even» o «eso es todo».
- **Círculo animado**: se mueve con la voz de Even (escuchando respira, pensando gira).
- **«Hola Even»**: con el interruptor activado, Even escucha su nombre aunque la app esté cerrada (servicio con notificación fija). Funciona también «Hola Even, abre YouTube».
- **Control del celular** (con Gemini function calling): abrir apps, buscar en Google/YouTube, Maps, volumen, linterna, alarmas, temporizadores, notificaciones. Con el permiso de **Accesibilidad**: inicio, atrás, recientes, bloquear pantalla y abrir apps con la app cerrada. Android no permite cerrar otras apps; "cerrar" lleva al inicio.

Archivos nuevos: `EvenEngine.kt`, `EvenOrb.kt`, `EvenListenerService.kt`, `PhoneActions.kt`, `res/xml/even_accessibility.xml`.

## Tareas y comandos rápidos (diciembre 2026)

- **Tareas**: nueva pestaña para deberes y pendientes. Se agregan a mano o con Even («agrega tarea: estudiar química para el viernes»), se tachan con la casilla o diciéndole a Even («ya terminé la de química») y cada una tiene descripción, fecha y botón «✨ Recomendaciones».
- **Comandos rápidos**: «abre WhatsApp», «atrás», «ve al inicio», «sube el volumen», «prende la linterna» se ejecutan al instante sin pasar por Gemini y sin respuesta hablada.
- Cuando Gemini hace una acción sencilla, Even no la comenta: solo aparece «✓ …» en el chat.

Archivos nuevos: `TaskStore.kt`, `TasksScreen.kt`.

## Instalación
1. Abrir la carpeta SmartGlassesAI en Android Studio.
2. Añadir `app/google-services.json` del proyecto original (no compartir públicamente).
3. Configurar Firebase AI Logic y App Check correctamente; los tokens de depuración deben registrarse en Firebase Console solo para pruebas.
4. Compilar e instalar. Conceder micrófono. Para leer notificaciones, pulsar «Permitir acceso a notificaciones» y habilitar el servicio.
5. En Android 12+ conceder BLUETOOTH_CONNECT en Ajustes > Aplicaciones > SmartGlassesAI > Permisos para consultar dispositivos vinculados.

## Limitaciones
- No se ha validado compilación en un entorno Android SDK ni en un teléfono físico.
- App Check puede seguir necesitando configuración en Firebase.
- La captura de notificaciones depende de los permisos y de lo que cada aplicación publique; contenido sensible puede estar oculto.
- El servicio de notificaciones solo almacena en memoria hasta 30 entradas, sin persistencia.
- El micrófono no permanece siempre activo.
- La pantalla de gafas es una simulación: se requiere el modelo de hardware, SDK y protocolo Bluetooth para implementar la proyección real.
