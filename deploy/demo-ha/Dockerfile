FROM python:3.15.3-slim
WORKDIR /app
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt
COPY gateway.py bootstrap.py verify_public.py native_gateway.py design_proxy.py updater.py entities.json dashboard.json ./
USER 65532:65532
CMD ["python", "gateway.py"]
