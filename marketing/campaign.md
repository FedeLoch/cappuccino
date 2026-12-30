# Campaña de lanzamiento

Del 4 de enero al 28 de febrero de 2027. Las piezas se dibujan con `swift marketing/cards.swift`.

## La idea

**This is an ad for an app with no ads.**

El aviso hace reír, dice lo que nos diferencia y se entiende en dos segundos. Después viene la razón
para quedarse: **la tirada de la semana**. Cada lunes sale una referencia del dado y todos dibujan la
misma. *Same roll. Your drawing.*

- **Para quién:** gente que dibuja en una tablet Android, o en la compu con tableta gráfica, y no
  quiere pagar una suscripción ni ver anuncios.
- **Qué tiene que recordar:** es gratis, no tiene anuncios y te ayuda cuando no sabés qué dibujar.
- **Quién habla:** el ink blot en las piezas. En las comunidades, vos, en primera persona.

## Calendario

| Fechas | Qué pasa | Pieza |
|---|---|---|
| 4 al 17 de enero | Preparar: versión nueva en la beta, probada en la tablet. Grabar los tres videos. | |
| Lunes 18 de enero | Empieza el juego: tirada 1 | `campaign-roll-1.png` |
| 19 al 24 de enero | Presentar la app en una comunidad de dibujo y una de Android | `campaign-dice.png` |
| Lunes 25 de enero | Tirada 2, con los dibujos de la primera | `campaign-roll-2.png` |
| Lunes 1 de febrero | Tirada 3. Escribirles a diez artistas | `campaign-roll-3.png` |
| Lunes 8 de febrero | Tirada 4 | `campaign-roll-4.png` |
| Martes 9 de febrero | **Lanzamiento:** el aviso en todas las redes y Show HN | `campaign-no-ads.png`, `campaign-no-ads-story.png` |
| Jueves 11 de febrero | Product Hunt | `campaign-no-ads.png` y capturas |
| 15 al 28 de febrero | Una tirada por semana, y mostrar los dibujos de la gente | Tiradas nuevas |

Show HN y Product Hunt van en días distintos para poder contestar todos los comentarios.

## Los tres videos

Verticales, de 10 a 20 segundos, sin voz y con texto grande.

1. **El aviso.** Cae una gota en una hoja vacía y se convierte en el ink blot. Texto: "This is an ad for
   an app with no ads." El blot se queda quieto, mirando. Texto: "That's it. That's the ad."
2. **El dado.** Hoja vacía, tres tiradas rápidas, frená en la casa torcida. Dibujala encima en 3D, girala
   y terminá con el dibujo pintado. Texto: "Blank page? Roll the dice."
3. **La vuelta.** Empezá con un dibujo que parece plano. A los dos segundos, giralo. Texto: "Wait, it turns."

## Textos listos

### El aviso (Instagram, Threads, Bluesky)

> This is an ad for an app with no ads.
>
> Cappuccino is a free drawing app for Android tablets, and it runs in your browser too. No accounts. No tracking. One small ink blot.
>
> https://fedeloch.github.io/cappuccino/

> Este es un anuncio de una app sin anuncios.
>
> Cappuccino es una app de dibujo gratis para tablets Android, y también anda en el navegador. Sin cuentas. Sin rastreo. Con una manchita de tinta.

### La tirada de la semana

> Roll 1: the house that leans. 🎲
>
> Same roll, your drawing. Paint it, ink it, move in, burn it down. Any app, any medium.
>
> Post it with #CappuccinoRoll by Sunday and I'll share my favorites on Monday.

> Tirada 1: la casa que se inclina. 🎲
>
> La misma tirada, tu dibujo. Pintala, entintala, mudate, prendela fuego. Con cualquier app o en papel.
>
> Subila con #CappuccinoRoll hasta el domingo y el lunes comparto mis favoritas.

### Reddit, comunidades de dibujo

Título: **I kept freezing in front of a blank page, so I put dice in my drawing app**

> I draw on an Android tablet and I've been building a free app for it. The part I'm enjoying most: you roll a dice and it builds a 3D house, city, person, or face you can turn, light, and draw on top of. A slider takes it from realistic to storybook.
>
> It's free, with no ads and no account. You can try it in a browser on a computer, and there's a beta for Android tablets.
>
> I'd love to know what you'd want the dice to build next.

Usalo solo si es verdad que te pasa. Si no, contá la razón real por la que lo hiciste.

### Reddit, comunidades de Android

Título: **Cappuccino: a free, open-source drawing app for tablets, with no ads, accounts, or tracking**

> Layers, masks, brushes you can shape, animation, comic pages, PSD export, and layers you can draw on in 3D. Everything runs on the device, and the source is on GitHub under MIT.
>
> It's in beta, made for tablets with a pen, and I've mostly tested it on one: the XPPen Magic Drawing Pad. If you have another tablet, reports about pen pressure and speed would help me a lot. Phones are too narrow for it.

### Show HN

Título: **Show HN: Cappuccino – Open-source drawing app, the same C++ engine on Android and the web**

URL: https://fedeloch.github.io/cappuccino/app/

> Cappuccino is a free illustration app. The painting engine is C++ on OpenGL ES 3. On Android it sits under Kotlin views, and on the web the same engine is compiled to WebAssembly.
>
> Two parts I'd like feedback on. You can draw on 3D surfaces and turn the drawing. And it builds references from seeds: houses, cities, people, and faces, from realistic to exaggerated.
>
> There's a small companion that comments on your values, palette, and composition. It measures the image on your device. It isn't generative AI, and it never draws for you.
>
> It works best with a pen on a computer or an Android tablet. It isn't made for phone screens.

### Product Hunt

- **Nombre:** Cappuccino
- **Frase:** A free drawing app with no ads and a tiny ink friend
- **Primer comentario:** el texto de Reddit para comunidades de dibujo.

### A un artista

> Hi [name], your [a specific piece] made me want to draw [what it made you want to draw].
>
> I make Cappuccino, a free drawing app for Android tablets. Each week I roll a random 3D reference and people draw their own version. Would you like to draw one? Use whatever app you like. I'd credit you and link to your work.
>
> No worries at all if not.

Uno por uno y nombrando una obra real. Si le pagás o le regalás algo, tiene que decirlo en el posteo.

## Preguntas que van a hacer

- **¿Usa IA?** The companion measures your image on your device: values, colors, and composition. It doesn't generate images, it never draws for you, and your art isn't used to train anything.
- **¿Usaste IA para programarla?** Contestá la verdad, corto y sin vueltas. Muchos artistas lo van a preguntar, y esconderlo haría más daño que decirlo.
- **¿Cómo se mantiene gratis?** Con aportes voluntarios, y el código es abierto.
- **¿iPad?** Not as an app. It's made for Android tablets, and there's a web version for computers.
- **¿Teléfono?** No por ahora: la pantalla es muy angosta.

## Qué mirar cada lunes

Sin agregar rastreo al sitio, porque prometimos no tenerlo.

| Qué | Dónde | Meta al 28 de febrero |
|---|---|---|
| Personas en la beta | Play Console | 150 |
| Dibujos de las tiradas | El hashtag | 60 |
| Estrellas | GitHub | 200 |
| Personas que vuelven a dibujar otra tirada | A mano | 15 |

Las metas son una apuesta para tener contra qué comparar, no un pronóstico. La última es la que más
importa: si vuelven, el juego funciona. Si después de la tirada 3 hay menos de cinco dibujos por semana,
cambiá el juego antes de lanzar.

## Plata

La campaña funciona con cero. Si querés poner algo, pagales a dos o tres artistas chicos para que
dibujen una tirada, antes que comprar anuncios.
