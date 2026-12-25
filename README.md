# Dream Lens

Viseur Android pour préparer des photos argentiques au **Canon 7** avec un **25 mm f/3.5**, un
**50 mm f/0.95** et un **135 mm f/3.5**.

## Les deux modes

- **Viseur** : une vue large avec le cadre lumineux de l'objectif et la tache du télémètre. L'image
  se dédouble tant que la bague n'est pas à la bonne distance.
- **Rendu photo** : le cadre 24×36 tel qu'il sera sur le négatif, avec le flou correspondant à
  l'objectif, au diaphragme et à la distance réglée sur la bague.

## Utilisation

1. Visez : le point central est mesuré en continu par l'autofocus. Touchez l'image pour mesurer un
   autre point (pendant 6 secondes).
2. La distance mesurée apparaît (« Sujet ≈ … ») et un point vert la marque sur la bague.
3. Tournez la bague en glissant le doigt, ou touchez « → bague ».
4. La ligne sous l'image donne la zone nette et dit si le sujet y est.
5. « ● Garder » enregistre l'aperçu dans `Images/DreamLens`, pour le comparer au tirage.

### Étalonner la distance (à faire en premier)

La précision de l'autofocus varie beaucoup d'un téléphone à l'autre. Placez un sujet à 1 m
(mètre ruban), visez-le au centre, touchez « Sujet ≈ … », saisissez `1` puis « Étalonner ».
Recommencez à 3 m. « Utiliser tel quel » impose une distance sans toucher à l'étalonnage.

## Installer

Récupérez l'APK dans l'onglet **Actions** du dépôt GitHub (artefact `DreamLens-debug`), ou
compilez-le (JDK 17 ou plus récent, SDK Android 35) :

```bash
./gradlew assembleDebug
```

Puis installez `app/build/outputs/apk/debug/app-debug.apk` sur le téléphone, en autorisant les
sources inconnues. Il faut Android 11 ou plus récent et un processeur 64 bits. L'APK pèse environ
75 Mo, surtout à cause du modèle de profondeur. La compilation télécharge ce modèle
([MiDaS v2.1 small](https://github.com/isl-org/MiDaS), licence MIT).

Chaque compilation de débogage peut être signée avec une clé différente : s'il refuse la mise à
jour, désinstallez l'ancienne version (l'étalonnage sera à refaire).

## Ce qui est calculé, ce qui est approché

| Élément | Fiabilité |
| --- | --- |
| Cadrage 24×36 (dont le resserrement à courte distance) | Calcul optique ; dépend des dimensions du capteur annoncées par le téléphone |
| Profondeur de champ (cercle de confusion 0,03 mm) | Calcul optique |
| Distance du sujet | Autofocus du téléphone : indicative, moins précise au-delà de 2 à 3 m |
| Flou d'arrière-plan | Taille calculée, mais profondeur estimée par un réseau de neurones : erreurs possibles sur les cheveux, branches, vitres |
| Vignetage et bokeh en « œil de chat » | Estimation à l'œil, non mesurée sur vos objectifs |
| Télémètre (base 59 mm) | Principe fidèle ; précision limitée par la mesure de distance |

L'application ne simule ni l'exposition, ni le rendu du film, ni la parallaxe.

**À f/0.95 et 1 m, la zone nette ne fait que 2 cm environ : aucun téléphone ne mesure aussi
finement. Le télémètre du Canon 7 reste le juge de la mise au point.**

## À vérifier sur vos objectifs

Les distances minimales supposées sont 1 m (25 et 50 mm) et 1,5 m (135 mm). Elles se règlent dans
`app/src/main/kotlin/com/dreamlens/finder/core/Lens.kt`.

Le viseur du Canon 7 ne couvre pas le 25 mm : l'application montre alors la vue d'un viseur
externe. Ce champ demande en général l'ultra grand-angle du téléphone.

## Code

- `core/` : optique, correction de distance (testé : `./gradlew testDebugUnitTest`)
- `camera/` : CameraX et modèle de profondeur
- `render/` et `assets/shaders/` : flou, télémètre, vignetage (OpenGL ES 3)
- `ui/` : écran, bague de mise au point, cadres
