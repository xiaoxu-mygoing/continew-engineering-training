"""Check the HTTP contract of the API or the authenticated SOAP service."""

import json
import os
import sys
from urllib.request import Request, urlopen
from xml.etree import ElementTree


def ready(service, port):
    if service == "api":
        request = Request(f"http://127.0.0.1:{port}/system/common/dict/option/site")
        with urlopen(request, timeout=4) as response:
            result = json.load(response)
        return result.get("success") is True and isinstance(result.get("data"), list)

    request = Request(f"http://127.0.0.1:{port}/services/training-rag.wsdl",
                      headers={"X-Training-Rag-Key": os.environ["TRAINING_RAG_SERVICE_KEY"]})
    with urlopen(request, timeout=4) as response:
        definition = ElementTree.parse(response).getroot()
    return definition.find("{http://schemas.xmlsoap.org/wsdl/}service[@name='TrainingRagTasksService']") is not None


if __name__ == "__main__":
    ports = {"api": 8000, "rag": 18110}
    service_name = sys.argv[1]
    sys.exit(0 if ready(service_name, ports[service_name]) else 1)
