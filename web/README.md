# HideLocate Web

Versión web progresiva (PWA) de **HideLocate**, conectada a la misma base de datos de Firebase Firestore que la app Android para que podáis jugar mezclando móviles Android, iPhone y ordenadores.

## Qué incluye
- Inicio de sesión con **Google** (compatible con las reglas de seguridad de la sala en la nube).
- **Tema Claro, Oscuro y Sistema** con persistencia local.
- **Varios jugadores en un mismo móvil/navegador**: añade hasta 6 amigos extra desde la pantalla de unirse o dentro de la sala de espera, alterna entre ellos con un toque en el HUD y márcalos como encontrados por separado.
- **Crear y unirse a salas** con código de 5 dígitos, botón **Invitar** o enlace directo `?code=12345`, con mapa interactivo para fijar el centro y el radio de la zona.
- **Compatibilidad total con salas Android**: consultas filtradas según las reglas de privacidad de Firestore (`positions`, `messages`, `decoyBursts`), zonas circulares y **polígonos personalizados**, **anillo interior prohibido** (Cierre Invertido), **Cierre Relámpago**, **Zona de reunión**, **Círculo de Sigilo**, **Multiclón GPS**, respuestas automáticas a la **Brújula de Proximidad**, monedas y **Tienda táctica**.
- **Mapa interactivo OpenStreetMap (Leaflet)** con zoom pellizcando con los dedos, botones `＋`/`−`/`◎` y respaldo de radar en canvas sin conexión.
- **Power-ups laterales** separados del chat, **notas de voz** grabables y reproducibles entre Web y Android, sirena de alarma y narrador en español mediante Web Speech API.

## Cómo probarlo o publicarlo
1. Sirve la carpeta `web/` con cualquier servidor estático (por ejemplo `npx serve web` o Firebase Hosting).
2. Para que Google Sign-In funcione en el dominio donde lo alojes, añade ese dominio en **Firebase Console → Authentication → Settings → Authorized domains**.
