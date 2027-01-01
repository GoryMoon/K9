(do
  ;; Imports and aliases
  (require '[clojure.string :as str])
  (require '[clojure.pprint :as pp])
  (require '[clojure.math.numeric-tower :as math])

  ;; Internal use
  (defn wrap-result [res]
    {:res res :delete-self @*delete-self*})

  (defn exec [res nofn & args]
    (wrap-result
      (if (and (ifn? res) (not nofn))
        (if (and (empty? args)
                 (or (map? res) (set? res) (vector? res) (keyword? res)))
          (try (res) (catch Exception _ res))
          (apply res args))
        res)))

  ;; Convenience functions
  (defn codeblock [s & { type :type }] (str "```" type "\n" s "\n```"))

  (defn delete-self []
    (reset! *delete-self* true))

  ;; Embed utilities
  (defn embed-field [embed t d i] (.field embed t d (boolean i)))

  (defn embed-create [title desc & fields]
    (let [builder (com.tterrag.k9.util.EmbedCreator/builder)]
      (when title (.title       builder title))
      (when desc  (.description builder desc))
      (doseq [[t d i] (partition 3 fields)] (embed-field builder t d i))
      builder))

  (defn embed-stamp
    ([embed] (embed-stamp embed (java.time.Instant/now)))
    ([embed timestamp] (.timestamp embed timestamp) embed))

  ;; Simple embed function bindings
  (defn embed-color [embed r g b] (.color embed (int r) (int g) (int b)))
  (defn embed-image [embed url] (.image embed url))
  (defn embed-thumb [embed url] (.thumbnail embed url))
  (defn embed-url   [embed url] (.url embed url))
  (defn embed-aname [embed name] (.authorName embed name))
  (defn embed-aicon [embed url] (.authorIcon embed url))
  (defn embed-aurl  [embed url] (.authorUrl embed url))
)
