# SmartGlasses AI — Prototipo 1

## Funciones
- Micrófono por pulsación y respuestas con Gemini 2.5 Flash.
- Selector de voz + texto o solo texto.
- Traducción con Gemini a inglés, español o francés.
- Comando «revisa mis mensajes nuevos»: muestra notificaciones capturadas desde que Android activa el servicio; no lee el historial completo de WhatsApp.
- Vista previa del texto para las gafas en el teléfono.
- Consulta de dispositivos Bluetooth ya vinculados; NO transmite aún a gafas reales.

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
