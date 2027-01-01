(ns k9.sci-sandbox
  (:require [sci.core :as sci]
            [clojure.pprint]
            [clojure.math.numeric-tower])
  (:import [com.tterrag.k9.util EmbedCreator EmbedCreator$EmbedBuilder]
           [java.time Instant Duration LocalDate ZoneOffset]
           [java.util UUID Random]))

(def ^:dynamic *deadline-ns* Long/MAX_VALUE)

(defn- copy-ns-fns [ns-sym]
  (let [sci-ns (sci/create-ns ns-sym nil)]
    (into {}
          (for [[sym v] (ns-publics ns-sym)
                :when (not (:macro (meta v)))]
            [sym (sci/copy-var* v sci-ns)]))))

(def ^:private allowed-classes
  {'com.tterrag.k9.util.EmbedCreator              EmbedCreator
   'com.tterrag.k9.util.EmbedCreator$EmbedBuilder EmbedCreator$EmbedBuilder
   'java.time.Instant                             Instant
   'java.time.Duration                            Duration
   'java.time.LocalDate                           LocalDate
   'java.time.ZoneOffset                          ZoneOffset
   'java.util.UUID                                UUID
   'java.util.Random                              Random
   'java.lang.Math                                Math
   'java.lang.String                              String
   'java.lang.Number                              Number
   'java.lang.Integer                             Integer
   'java.lang.Long                                Long
   'java.lang.Double                              Double
   'java.lang.Boolean                             Boolean
   'java.lang.Character                           Character
   'java.lang.Object                              Object
   'java.lang.Exception                           Exception
   'java.lang.IllegalArgumentException            IllegalArgumentException
   'java.lang.ArithmeticException                 ArithmeticException
   'java.lang.IndexOutOfBoundsException           IndexOutOfBoundsException
   'java.lang.NullPointerException                NullPointerException})

(def ^:private denied-vars
  '[future future-call pmap pcalls pvalues agent send send-off
    slurp spit read-line alter-var-root intern ns-unmap])

(defn create-sandbox [var-names init-source timeout-error-fn]
  (let [k9-ns   (sci/create-ns 'k9.sandbox nil)
        var-map (into {}
                      (for [n var-names]
                        [n (sci/new-dynamic-var (symbol n) {} {:ns k9-ns})]))
        ns-vars (into {}
                      (for [[n v] var-map]
                        [(symbol n) v]))
        opts    {:classes      allowed-classes
                 :deny         denied-vars
                 :namespaces   {'k9.sandbox                 ns-vars
                                'clojure.math.numeric-tower (copy-ns-fns 'clojure.math.numeric-tower)
                                'clojure.pprint             (copy-ns-fns 'clojure.pprint)}
                 :interrupt-fn (fn []
                                 (when (or (Thread/interrupted)
                                           (> (System/nanoTime) *deadline-ns*))
                                   (timeout-error-fn)))}
        ctx     (sci/init opts)]
    (sci/with-bindings {sci/ns k9-ns}
      (sci/eval-string* ctx init-source))
    {:ctx ctx :ns k9-ns :vars var-map}))

(defn eval-sandbox [sandbox code-str bindings-map out-writer in-reader timeout-ms]
  (let [forked       (sci/fork (:ctx sandbox))
        deadline     (+ (System/nanoTime) (* (long timeout-ms) 1000000))
        var-map      (:vars sandbox)
        sci-bindings (reduce-kv
                       (fn [acc k v]
                         (if-let [sv (get var-map k)]
                           (assoc acc sv v)
                           acc))
                       {sci/ns           (:ns sandbox)
                        sci/out          out-writer
                        sci/in           in-reader
                        sci/print-length 100
                        sci/print-level  10}
                       bindings-map)]
    (binding [*deadline-ns*  deadline
              *out*          out-writer
              *in*           in-reader
              *print-length* 100
              *print-level*  10]
      (sci/with-bindings sci-bindings
        (sci/eval-string* forked code-str)))))
