(ns k9.sci-sandbox
  (:require [sci.core :as sci]
            [clojure.pprint]
            [clojure.math.numeric-tower])
  (:import [com.tterrag.k9.util EmbedCreator EmbedCreator$EmbedBuilder]
           [java.awt Color]
           [java.math BigDecimal BigInteger RoundingMode]
           [java.net URLDecoder URLEncoder]
           [java.nio.charset StandardCharsets]
           [java.security MessageDigest]
           [java.text DecimalFormat NumberFormat]
           [java.time DayOfWeek Duration Instant LocalDate LocalDateTime LocalTime Month OffsetDateTime Period Year ZonedDateTime ZoneId ZoneOffset]
           [java.time.format DateTimeFormatter]
           [java.time.temporal ChronoUnit]
           [java.util Base64 Base64$Decoder Base64$Encoder Locale Random UUID]
           [java.util.regex Matcher Pattern]))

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
   'java.awt.Color                                Color
   'java.math.BigDecimal                          BigDecimal
   'java.math.BigInteger                          BigInteger
   'java.math.RoundingMode                        RoundingMode
   'java.net.URLDecoder                           URLDecoder
   'java.net.URLEncoder                           URLEncoder
   'java.nio.charset.StandardCharsets             StandardCharsets
   'java.security.MessageDigest                   MessageDigest
   'java.text.DecimalFormat                       DecimalFormat
   'java.text.NumberFormat                        NumberFormat
   'java.time.DayOfWeek                           DayOfWeek
   'java.time.Duration                            Duration
   'java.time.Instant                             Instant
   'java.time.LocalDate                           LocalDate
   'java.time.LocalDateTime                       LocalDateTime
   'java.time.LocalTime                           LocalTime
   'java.time.Month                               Month
   'java.time.OffsetDateTime                      OffsetDateTime
   'java.time.Period                              Period
   'java.time.Year                                Year
   'java.time.ZonedDateTime                       ZonedDateTime
   'java.time.ZoneId                              ZoneId
   'java.time.ZoneOffset                          ZoneOffset
   'java.time.format.DateTimeFormatter            DateTimeFormatter
   'java.time.temporal.ChronoUnit                 ChronoUnit
   'java.util.Base64                              Base64
   'java.util.Base64$Decoder                      Base64$Decoder
   'java.util.Base64$Encoder                      Base64$Encoder
   'java.util.Locale                              Locale
   'java.util.Random                              Random
   'java.util.UUID                                UUID
   'java.util.regex.Matcher                       Matcher
   'java.util.regex.Pattern                       Pattern
   'java.lang.Math                                Math
   'java.lang.String                              String
   'java.lang.StringBuilder                       StringBuilder
   'java.lang.Number                              Number
   'java.lang.Byte                                Byte
   'java.lang.Short                               Short
   'java.lang.Integer                             Integer
   'java.lang.Long                                Long
   'java.lang.Float                               Float
   'java.lang.Double                              Double
   'java.lang.Boolean                             Boolean
   'java.lang.Character                           Character
   'java.lang.Object                              Object
   'java.lang.Exception                           Exception
   'java.lang.RuntimeException                    RuntimeException
   'java.lang.IllegalArgumentException            IllegalArgumentException
   'java.lang.IllegalStateException               IllegalStateException
   'java.lang.NumberFormatException               NumberFormatException
   'java.lang.UnsupportedOperationException       UnsupportedOperationException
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
