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
