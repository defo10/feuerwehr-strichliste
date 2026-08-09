(ns feuerwehr-strichliste.device.db
  "Per-device display settings: how much of the screen's right edge is unusable on this particular
  tablet, because of its bezel, case or mount.

  This describes one piece of hardware, so it is device plumbing and lives at a konserve key
  alongside [:sync :config] — never in the snapshot. A second tablet, or a restore from the
  backup, must not inherit this one's mounting.")

(def store-key [:device :config])

(def max-inset 120)

(defn clamp-inset
  "Anything that is not a usable pixel value becomes 0. Applied both to what the slider sends and
  to what comes back from storage, so a hand-edited or corrupted value cannot push the alphabet bar
  off-screen with no way to reach the setting that would fix it."
  [value]
  (let [n (js/parseInt value 10)]
    (if (js/isNaN n)
      0
      (min max-inset (max 0 n)))))

(def default-ui
  {:device {:right-inset 0}})
