(ns dao.nao.wgpu
  "Host-local GPU stream composition."
  (:require [dao.nao.wgpu.device :as device]))


(def ^:no-doc create-default-facts! device/create-default-facts!)
(def ^:no-doc deposit! device/deposit!)
(def ^:no-doc open-with! device/open-with!)
(def open-gpu! device/open-gpu!)
