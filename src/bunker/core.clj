(ns bunker.core
  "Main entry point for the Bunker Maritime Automation platform.
   Starts the database/ledger layer and launches the HTTP dashboard."
  (:require [bunker.db :as db]
            [bunker.web :as web]
            [clojure.tools.logging :as log])
  (:gen-class))

(defn -main
  "Initialize persistence and start the Ring/Jetty HTTP server."
  [& _args]
  (log/info "Starting Bunker Compliance Platform...")
  ;; Initialize database
  (db/db-init!)
  ;; Start web server
  (web/start-server!)
  (log/info "Bunker service successfully initialized.")
  
  ;; Keep the thread alive if running via java -jar (AOT compiled)
  ;; For Babashka, the task handles the lifecycle, but we can park/wait
  ;; or deref a promise to keep it running in stand-alone execution.
  (let [p (promise)]
    ;; Shutdown hook to gracefully stop jetty
    (.addShutdownHook (Runtime/getRuntime)
                      (Thread. (fn []
                                 (web/stop-server!)
                                 (deliver p true))))
    @p))
