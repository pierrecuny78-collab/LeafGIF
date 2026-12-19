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
