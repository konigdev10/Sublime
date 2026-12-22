# Sublime Android V2.0 — pour Samarange

## Ce que fait cette application
Sublime agit sur ton téléphone, **sans Internet** :

**Fichiers** (dans UN dossier que tu choisis) : lister, créer un dossier, renommer, déplacer, copier,
supprimer (corbeille), restaurer, lire et écrire un fichier texte, remplacer un mot, chercher,
ranger par type (Images, Documents, Vidéos, Audio, Archives), renommer en série.

**Téléphone** : ouvrir une application, ouvrir les réglages (Wi-Fi, Bluetooth, batterie…), allumer la lampe,
minuteur, alarme, rappels avec notification, ouvrir le composeur d'appel avec un numéro.

**Voix** : lecture des réponses à voix haute ; micro (écran de reconnaissance vocale d'Android).

**Sécurité** : confirmation avant toute suppression ou modification en masse (avec aperçu de ce qui va changer) ;
suppression = corbeille d'abord ; journal de toutes les actions (« journal ») ; bouton **Arrêt** immédiat ;
5 interrupteurs de permissions dans « Réglages » ; aucun accès Internet ; jamais de mots de passe.

## Les commandes
Tape « aide » dans l'application. Exemples :
- renomme a.txt en b.txt • déplace b.txt dans Cours • supprime b.txt • restaure b.txt
- range mes fichiers par type • renomme en série les .jpg avec le préfixe Vacances
- ouvre WhatsApp • minuteur 10 minutes • rappelle-moi demain à 8h de réviser

## Première utilisation
1. Ouvre **Réglages et permissions** → « Choisir le dossier de travail ».
2. Android n'accepte pas toujours « Téléchargements » ou la racine du téléphone. **Crée un dossier « Sublime »**
   (dans Documents par exemple), mets-y les fichiers à gérer, et choisis-le.
3. Au premier rappel, Android te demande d'autoriser les notifications : accepte.

## Ce que cette version NE fait PAS (honnêtement)
- **Ce n'est pas une IA qui discute.** Elle comprend des commandes écrites d'une certaine façon. Pour discuter librement, utilise la page Sublime (version IA, avec Internet).
- Elle n'accède pas à ton téléphone entier : seulement au dossier choisi (c'est une protection d'Android, volontaire).
- Elle ne peut pas désactiver le Wi-Fi ou envoyer des messages à ta place : Android l'interdit aux applications ; elle ouvre l'écran des réglages et c'est toi qui touches.
- Appels : seulement par numéro, et c'est toi qui appuies sur « appeler ». Pas d'accès aux contacts.
- Les rappels peuvent avoir quelques minutes de décalage (économie d'énergie d'Android).
- Le micro ouvre l'écran vocal de Google ; il peut demander Internet selon ton téléphone.

## État des tests
- Compréhension des commandes : 9 groupes de tests automatiques réussis.
- Interface avec un FAUX Android : 24 vérifications réussies.
- **Le code Kotlin (la partie Android) n'a jamais été compilé ni lancé sur un vrai téléphone.** Il peut rester des erreurs de compilation ou des comportements différents sur ton itel A90. Teste d'abord dans un dossier d'essai.

## Pour obtenir l'APK
Envoie le dossier (ou le fichier .zip) à ton cousin avec `LISEZ_MOI_COUSIN.md`.
