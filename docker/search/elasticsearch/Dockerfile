# Pin ES and IK to the same version. Mismatched plugin versions fail at startup
# and can also make analyzer behavior differ from the frozen search contract.
FROM docker.elastic.co/elasticsearch/elasticsearch:8.13.4

# analysis-ik supplies Chinese tokenization used by contests search fields.
RUN bin/elasticsearch-plugin install --batch \
    https://get.infini.cloud/elasticsearch/analysis-ik/8.13.4
