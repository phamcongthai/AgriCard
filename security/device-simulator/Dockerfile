FROM python:3.13-slim
WORKDIR /app
COPY security/device-simulator/requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt && useradd --uid 10001 --create-home agricard
COPY security/device-simulator/*.py ./
RUN mkdir /state && chown agricard:agricard /state
USER agricard
CMD ["python", "-u", "simulator.py"]
