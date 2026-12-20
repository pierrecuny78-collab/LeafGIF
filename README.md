# LeafGIF

Bibliothèque Android locale de GIF animés et de courtes vidéos-mèmes, triée comme tu veux.

- Import multiple (GIF, WebP animé, MP4, WebM) et partage entrant depuis une autre application.
- Aperçu animé directement dans la grille, lecture plein écran en boucle, pause au toucher, vitesse réglable pour les vidéos.
- Recherche (nom, étiquettes, sans accents), catégories colorées créables/renommables/supprimables, favoris, tri libre (monter/descendre), renommer, étiquettes, corbeille récupérable.
- Couleurs propres à LeafGIF : palettes (signature « Néon violet »), clair/sombre/automatique, accent libre, réglages gardés dans l'application.
- Export/import JSON de l'organisation (catégories, noms, favoris, étiquettes) sans doublons.
- Migration sans perte depuis la 0.1.0 : l'ancienne clé `gifs` est lue et conservée intacte.
- Les fichiers d'origine ne sont jamais déplacés ni modifiés ; le classement vit dans une couche séparée.
- Journal de crash lisible dans les Réglages.

## Limite honnête

Android ne permet pas à LeafGIF de lire le clavier Gboard/Samsung des autres applications ni de récupérer tout seul les GIF que tu y vois. Enregistre le GIF sur ton téléphone puis importe-le, ou partage-le vers LeafGIF depuis l'application où tu le vois. LeafGIF sert ensuite de source de partage rapide en un toucher.

GitHub Actions lance les tests unitaires et compile les APK Debug et Release (Release non signée, aucune signature stable configurée).

## Version 0.2.1 — correctif d'ouverture

La 0.2.0 assemblée à la main fermait dès l'ouverture : classes `R` des
bibliothèques absentes du fichier et versions Compose/AndroidX mélangées
(53 classes référencées introuvables dans l'APK livrée). La 0.2.1 est
compilée par Gradle avec le BOM Compose cohérent du projet, vérifiée
0 classe manquante dans l'APK finale, même package, même icône, même
signature Debug locale : installation par-dessus, sans désinstaller,
données et migration clé `gifs` conservées. Journal de crash installé
dès l'Application et écran d'erreur hors Compose (framework Android seul).

## Version 0.2.0 — fonctions

Recherche en haut, catégories et sous-catégories colorées à toucher, grille dense
réglable (portrait/paysage) ou flux vertical, favoris, récents (historique de
lecture), aléatoire, appui long + sélection multiple, annuler après corbeille,
notes et étiquettes multiples par GIF, informations fichier, doublons détectés
(badge « Doublon ? »), tri nom/date/taille/favoris/plus regardés/ordre libre
(monter/descendre), plein écran boucle/pause/vitesse, copier/partager rapide,
statistiques simples, densité, taille de texte, mode calme (aperçus figés),
message d'accueil éditable, sauvegarde automatique, export/import JSON complet
de l'organisation, journal de crash.

## Version 0.3.0 — Pinterest vidéos/GIF, grandes quantités

Pinterest proprement, sans scraping ni contournement, sans permission
INTERNET et sans téléchargement direct des médias Pinterest :

- Partage entrant depuis Pinterest et les autres applications : fichier
  GIF/vidéo, mais aussi lien/texte (épingle partagée classée directement,
  titre conservé quand Pinterest le donne, jamais inventé).
- Collage de lien Pinterest dans l'application : classement automatique
  quand le type est déterminable (« Pinterest GIF », « Pinterest vidéos »),
  sinon « Liens Pinterest » ; catégorie, description et tableau modifiables.
- Import JSON d'échange commun `leaf-pinterest-exchange` et export
  LeafPinterestRecovery tolérant : vidéos/GIF/liens importés avec titre,
  description, catégorie et tableau conservés ; les images sont signalées
  dans un compte rendu pour LeafMeme, jamais perdues en silence.
  Export du même format d'échange.
- Aperçu intégré pour les fichiers locaux ; pour un lien classé, carte
  classée + bouton discret « Ouvrir dans Pinterest ».
- Flux vertical plein écran type Pinterest/Instagram (seul l'élément
  courant joue), flux aléatoire, diaporama réglable, tableaux/collections,
  recherche avancée multi-mots indexée, filtres type/tableau/étiquette/
  taille/durée, tri par durée, mosaïque, image de couverture extraite
  depuis le fichier local, partage rapide, statistiques détaillées,
  personnalisation disposition/couleurs/densité/mode calme.
- Très grandes quantités : affichage par lots de 120, grilles paresseuses,
  cache d'aperçus borné, décodage échantillonné en arrière-plan, recherche
  indexée, bibliothèque fichier JSON atomique avec copie de secours et
  sauvegarde en arrière-plan, compteur honnête (vidéos/GIF, liens,
  catégories, tableaux, taille). Aucun contenu massif embarqué.
- Migration sans perte : anciennes préférences `library_v2` et clé `gifs`
  relues et conservées comme repli, originaux intacts, même icône, même
  signature Debug locale, installation par-dessus sans désinstaller.
- Écarté avec raison : conversion GIF ↔ vidéo (moteur lourd qui
  fragiliserait l'ouverture) ; téléchargement direct Pinterest (non permis).

## Version 0.3.1 — Vidéos/GIF distants importés par JSON, visibles dans l'app

- Correctif : un JSON d'échange donnant une URL directe de vidéo/GIF
  (par exemple Wikimedia Commons) s'importe maintenant en média lisible
  dans LeafGIF : aperçu dans la grille (miniature distante pour les
  vidéos, GIF animé pour les GIF, cache d'aperçus sur le téléphone),
  lecture plein écran en flux depuis l'URL directe, page source gardée
  comme lien d'origine. Étiquettes (texte ou liste) et miniature
  (`coverUrl`/`thumbnailUrl`) du JSON conservées ; type exact WebM/MP4/GIF.
- Permission INTERNET ajoutée pour ces aperçus/lectures distants
  uniquement. Pinterest inchangé : aucun média Pinterest téléchargé,
  l'épingle classée se rouvre dans Pinterest.
- Bibliothèque, catégories et données existantes conservées (nouveau
  champ facultatif `coverUrl`), même icône, même signature,
  installation par-dessus sans désinstaller.

## Version 0.4.0 — Vidéos entières en défilant, tri et rangement complets

- Correctif affichage « vues de moitié quand je scrolle » : les aperçus
  étaient recadrés (`CENTER_CROP`) dans des cadres carrés/1,2 imposés et
  la mosaïque inventait des rapports quand les dimensions étaient
  inconnues. Maintenant tout s'affiche ENTIER (`FIT_CENTER`, jamais de
  crop) : flux vertical au vrai rapport largeur/hauteur (hauteur bornée,
  en-tête compact pour voir la carte entière), grille 5/4 avec miniature
  entière, mosaïque au vrai format, plein écran centré au vrai format
  avec marges haute/basse pour que compteur et panneau infos ne couvrent
  plus la vidéo, miniature entière pendant le chargement. Les dimensions
  réelles vues à l'affichage sont mémorisées.
- Tri et rangement : tris titre A→Z/Z→A, par catégories et par tableaux
  (en-têtes de sections dans le flux), aléatoire stable + bouton
  « Mélanger », tri mémorisé ; bouton « Ranger… » partout (grille, flux,
  lecteur, plein écran) : catégorie existante/nouvelle/sans catégorie
  et/ou tableau existant/nouveau/sans tableau ; sélection multiple
  (appui long, « Tout sélectionner ») rangée en lot ; ordre personnel
  ↑/↓ suivant l'ordre visible dans le flux, monter/descendre et
  premier/dernier dans les Options. Tout est persisté sans perte.
- Import JSON enrichi : identifiant stable anti-doublons (`id`),
  dimensions, durée, taille, auteur et licence lus dès l'import ;
  réimporter un fichier enrichit les éléments déjà présents (cases
  vides seulement) sans jamais toucher au rangement (catégorie, tableau,
  favori, note, ordre, titre). Auteur/licence affichés dans les Options
  et cherchables. Exports (échange + organisation) avec ces champs.
- Bibliothèque, catégories et données existantes conservées (nouveaux
  champs facultatifs `externalId`/`author`/`license`), même icône, même
  signature, installation par-dessus sans désinstaller.
